"""Manual main-only GitHub publishing. No signing credentials or website access."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

from verify_release import require, verify

REPO = "NielaoGanBu/tronclass-lite"
API = f"repos/{REPO}"
VERSION = re.compile(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)")


def semver(value):
    require(VERSION.fullmatch(value), "expected an unprefixed x.y.z version")
    return tuple(map(int, value.split(".")))


def gh(*args):
    return subprocess.check_output(["gh", *args], text=True, encoding="utf-8")


def source_version(build, expected):
    names = re.findall(r'^\s*versionName\s*=\s*"([^"]+)"\s*$', build, re.M)
    codes = re.findall(r"^\s*versionCode\s*=\s*([0-9]+)\s*$", build, re.M)
    require(names == [expected] and len(codes) == 1, "confirm the exact app/build.gradle.kts version")
    code = int(codes[0])
    require(semver(expected) > (2, 0, 2) and 202 < code <= 2_100_000_000, "requires a new version after 2.0.2")
    return code


def check_ref(env, checked_out):
    require(env["GITHUB_EVENT_NAME"] == "workflow_dispatch" and env["GITHUB_REPOSITORY"] == REPO
            and env["GITHUB_REF"] == "refs/heads/main", "only a main dispatch in the Lite repository is allowed")
    sha = env["GITHUB_SHA"]
    require(re.fullmatch("[0-9a-f]{40}", sha) and sha == checked_out, "checkout does not match dispatch SHA")
    require(gh("api", f"{API}/git/ref/heads/main", "--jq", ".object.sha").strip() == sha,
            "main advanced; start a fresh dispatch")
    return sha


def previous_release(name, code):
    # List all pages. Reject a stale 'latest' marker, a draft for this version or a reserved tag.
    prior = gh("api", f"{API}/releases/latest", "--jq", ".tag_name").strip()
    require(prior.startswith("v") and semver(prior[1:]) >= (2, 0, 2), "missing a trusted prior release")
    for kind, field in (("tags", "name"), ("releases", "tag_name")):
        lines = gh("api", f"{API}/{kind}?per_page=100", "--paginate", "--jq", f".[].{field}")
        for tag in lines.splitlines():
            version = tag.removeprefix("v")
            if VERSION.fullmatch(version):
                require(semver(name) > semver(version), "version already exists, is reserved or would roll back")
                require(semver(version) <= semver(prior[1:]), "newer reserved version; review prior releases")
    data = json.loads(gh("release", "download", prior, "--repo", REPO, "--pattern", "latest.json", "--output", "-"))
    require(data["versionName"] == prior[1:] and semver(name) > semver(prior[1:]), "prior version mismatch")
    require(type(data["versionCode"]) is int and 202 <= data["versionCode"] < code, "versionCode must increase")
    return data


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def prepare(apk, dest, name, code, notes, previous, tools):
    require(apk.is_file() and not apk.is_symlink() and 0 < apk.stat().st_size <= 128 * 1024 * 1024,
            "missing or invalid signed APK")
    filename = f"TronClass-Lite-{name}.apk"
    copied = dest / filename
    shutil.copyfile(apk, copied)
    metadata = {
        "versionCode": code, "versionName": name,
        "downloadUrl": f"https://github.com/{REPO}/releases/download/v{name}/{filename}",
        "sha256": sha256(copied), "force": False, "changelog": notes,
        "publishedAt": datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).date().isoformat(),
    }
    verify(metadata, dest, tools, previous)
    manifest = dest / "latest.json"
    manifest.write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    sums = dest / "SHA256SUMS"
    sums.write_text("".join(f"{sha256(p)}  {p.name}\n" for p in (copied, manifest)), encoding="ascii")
    return copied, manifest, sums


def publish(sha, name, notes, files):
    tag = "v" + name
    # Create only: a concurrent creator wins and this run stops. Never overwrite or delete an existing tag.
    gh("api", "--method", "POST", f"{API}/git/refs", "-f", f"ref=refs/tags/{tag}", "-f", f"sha={sha}")
    require(gh("api", f"{API}/git/ref/tags/{tag}", "--jq", ".object.sha").strip() == sha, "unexpected tag target")
    gh("release", "create", tag, *map(str, files), "--repo", REPO, "--verify-tag", "--target", sha,
       "--title", f"畅课 Lite {tag}", f"--notes={notes}", "--latest")
    release = json.loads(gh("api", f"{API}/releases/tags/{tag}"))
    require(not release["draft"] and not release["prerelease"], "release not public")
    actual = {a["name"]: a["digest"] for a in release["assets"]}
    require(actual == {p.name: "sha256:" + sha256(p) for p in files}, "published asset digest mismatch")
    print(f"Verified https://github.com/{REPO}/releases/tag/{tag}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("check", "stage", "publish"))
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    env = os.environ
    checkout = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    sha = check_ref(env, checkout)
    name, notes = env["CONFIRM_VERSION"], env["CHANGELOG"].strip()
    require(0 < len(notes) <= 4000, "release notes must contain 1 to 4000 characters")
    code = source_version(Path("app/build.gradle.kts").read_text(encoding="utf-8"), name)
    previous = previous_release(name, code)
    if args.phase == "check":
        print(f"Validated v{name} ({code}) at {sha}")
        return
    require(args.apk is not None, "signed APK required")
    tools = Path(env["ANDROID_HOME"]) / "build-tools" / "37.0.0"
    with tempfile.TemporaryDirectory() as work:
        files = prepare(args.apk, Path(work), name, code, notes, previous, tools)
        digest = sha256(files[0])
        if args.phase == "stage":
            with Path(env["GITHUB_OUTPUT"]).open("a", encoding="ascii") as output:
                output.write(f"apk_sha={digest}\n")
            return
        require(digest == env["SIGNED_SHA256"], "artifact changed after signing")
        check_ref(env, checkout)
        publish(sha, name, notes, files)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError) as exc:
        sys.exit(f"GitHub release stopped: {exc}")
