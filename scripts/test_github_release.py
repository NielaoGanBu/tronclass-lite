"""Synthetic fixtures only; never hit GitHub, invoke Gradle or load credentials."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import github_release as release

SHA = "a" * 40
OLD = {"versionCode": 202, "versionName": "2.0.2"}
META = dict(GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REPOSITORY=release.REPO,
            GITHUB_REF="refs/heads/main", GITHUB_SHA=SHA)


class GitHubReleaseTest(unittest.TestCase):
    def setUp(self):
        mock = patch.object(release, "gh")
        self.gh = mock.start()
        self.addCleanup(mock.stop)

    def test_only_dispatched_main_at_exact_sha(self):
        self.gh.return_value = SHA + "\n"
        self.assertEqual(SHA, release.check_ref(META, SHA))
        for change in ({"GITHUB_EVENT_NAME": "pull_request"}, {"GITHUB_EVENT_NAME": "push"},
                       {"GITHUB_REF": "refs/tags/main"}, {"GITHUB_REPOSITORY": "other/fork"}):
            with self.assertRaises(ValueError):
                release.check_ref(META | change, SHA)
        with self.assertRaises(ValueError):
            release.check_ref(META, "b" * 40)
        self.gh.return_value = "b" * 40
        with self.assertRaises(ValueError):
            release.check_ref(META, SHA)

    def test_exact_new_version_literals_required(self):
        build = '    versionName = "2.0.3"\n    versionCode = 203\n'
        self.assertEqual(203, release.source_version(build, "2.0.3"))
        for source, name in ((build, "2.0.4"), (build * 2, "2.0.3"),
                             (build.replace("203", "202"), "2.0.3"),
                             (build.replace("2.0.3", "2.0.2"), "2.0.2")):
            with self.assertRaises(ValueError):
                release.source_version(source, name)
        for invalid in ("v2.0.3", "2.0.03", "2.0.3; echo bad", "../test", ""):
            with self.assertRaises(ValueError):
                release.semver(invalid)

    def test_previous_is_the_github_manifest_not_a_stale_checkout(self):
        self.gh.side_effect = ["v2.0.2", "v2.0.1\nv2.0.2", "v2.0.2", json.dumps(OLD)]
        self.assertEqual(OLD, release.previous_release("2.0.3", 203))
        for call in self.gh.call_args_list[1:3]:
            self.assertIn("--paginate", call.args)

    def test_duplicate_draft_tag_stale_latest_and_reused_code_stop(self):
        for tags, releases, data in (
            ("v2.0.3", "", OLD), ("", "v2.0.3", OLD), ("v2.0.10", "", OLD),
            ("", "", OLD | {"versionName": "2.0.1"}), ("", "", OLD | {"versionCode": 203}),
            ("", "", OLD | {"versionCode": True}),
        ):
            self.gh.side_effect = ["v2.0.2", tags, releases, json.dumps(data)]
            with self.assertRaises(ValueError):
                release.previous_release("2.0.3", 203)

    def test_stage_exact_assets_and_verify_before_publishing(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp)
            apk = dest / "sample.bin"
            apk.write_bytes(b"fixture")
            notes = "line 1\n$(this is data, never shell)"
            with patch.object(release, "verify") as verify:
                files = release.prepare(apk, dest, "2.0.3", 203, notes, OLD, Path("mock-tools"))
            verify.assert_called_once()
            self.assertEqual(["TronClass-Lite-2.0.3.apk", "latest.json", "SHA256SUMS"], [p.name for p in files])
            meta = json.loads(files[1].read_text(encoding="utf-8"))
            self.assertEqual(verify.call_args.args[0], meta)
            self.assertEqual("https://github.com/NielaoGanBu/tronclass-lite/releases/download/"
                             "v2.0.3/TronClass-Lite-2.0.3.apk", meta["downloadUrl"])
            self.assertEqual(notes, meta["changelog"])
            self.assertEqual(hashlib.sha256(b"fixture").hexdigest(), meta["sha256"])
            sums = files[2].read_text(encoding="ascii")
            for p in files[:2]:
                self.assertIn(f"{release.sha256(p)}  {p.name}\n", sums)
            self.gh.assert_not_called()
            result = {"draft": False, "prerelease": False, "assets": [
                {"name": p.name, "digest": "sha256:" + release.sha256(p)} for p in files]}
            self.gh.side_effect = ["", SHA, "", json.dumps(result)]
            with patch("builtins.print"):
                release.publish(SHA, "2.0.3", notes, files)
            calls = self.gh.call_args_list
            self.assertIn("POST", calls[0].args)
            self.assertIn("sha=" + SHA, calls[0].args)
            self.assertIn("--verify-tag", calls[2].args)
            self.assertIn("--notes=" + notes, calls[2].args)
            result["assets"][0]["digest"] = "sha256:changed"
            self.gh.side_effect = ["", SHA, "", json.dumps(result)]
            with self.assertRaises(ValueError):
                release.publish(SHA, "2.0.3", notes, files)

    def test_invalid_apk_or_cert_cannot_stage_an_update(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp)
            apk = dest / "sample.bin"
            apk.write_bytes(b"fixture")
            with patch.object(release, "verify", side_effect=ValueError("wrong signer")):
                with self.assertRaises(ValueError):
                    release.prepare(apk, dest, "2.0.3", 203, "notes", OLD, Path("mock-tools"))
            self.assertFalse((dest / "latest.json").exists())
            self.gh.assert_not_called()

    def test_tag_race_is_not_corrected_by_overwriting(self):
        self.gh.side_effect = subprocess.CalledProcessError(1, "mock tag exists")
        with self.assertRaises(subprocess.CalledProcessError):
            release.publish(SHA, "2.0.3", "notes", [])
        self.assertEqual(1, self.gh.call_count)
        self.gh.side_effect = ["", "b" * 40]
        with self.assertRaises(ValueError):
            release.publish(SHA, "2.0.3", "notes", [])
        self.assertEqual(3, self.gh.call_count)
