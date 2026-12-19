"""Check the integrated USST debug APK offline. Does not install, sign or publish."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

from verify_release import PACKAGE, require

ROOT = Path(__file__).resolve().parents[1]
DEBUG_PACKAGE = PACKAGE + ".debug"
DEFAULT_APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"


def source_digest():
    """Digest of local bytes and POSIX paths, to identify the working tree used for a run."""
    files = [ROOT / path for path in (
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
        "gradle/wrapper/gradle-wrapper.properties", "app/build.gradle.kts", "schedule/build.gradle.kts",
    )]
    for module in ("app", "schedule"):
        for source_set in ("main", "debug"):
            files.extend(p for p in (ROOT / module / "src" / source_set).rglob("*") if p.is_file())
    digest = hashlib.sha256()
    for path in sorted(files, key=lambda p: p.relative_to(ROOT).as_posix()):
        digest.update(path.relative_to(ROOT).as_posix().encode("utf-8") + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def verify(apk, tools):
    def dump(kind, *args):
        return subprocess.check_output(
            [tools / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", kind, apk, *args],
            encoding="utf-8",
        )

    signing = subprocess.check_output(
        ["java", "-jar", tools / "lib/apksigner.jar", "verify", "--verbose", apk], encoding="utf-8",
    )
    require(re.search(r"^Verified using v2 scheme .*: true$", signing, re.M), "missing APK v2 signature")
    info = dump("badging")
    version = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info)
    require(version and version[1] == DEBUG_PACKAGE and "application-debuggable" in info.splitlines(),
            "expected the host debug application")
    labels = set(re.findall(r"^application-label[^:]*:'([^']*)'", info, re.M))
    require(labels == {"上理助手"}, "unexpected app label")
    require("native-code: 'arm64-v8a' 'x86_64'" in info.splitlines(), "unexpected debug ABIs")
    launcher = re.findall(r"^launchable-activity: name='([^']+)'", info, re.M)
    manifest = dump("xmltree", "--file", "AndroidManifest.xml")
    require(launcher == [PACKAGE + ".MainActivity"] and
            manifest.count('="android.intent.category.LAUNCHER"') == 1, "expected one host launcher")
    require("ScheduleActivity" not in manifest, "found a second schedule activity")
    widgets = manifest.count('="android.appwidget.provider"')
    require(widgets == 10, "expected ten widget providers")
    providers = re.findall(r':authorities\([^)]*\)="([^"]+)"', manifest)
    require(len(providers) == len(set(providers)) and
            {DEBUG_PACKAGE + ".fileprovider", DEBUG_PACKAGE + ".schedule.exports"}.issubset(providers),
            "file provider authorities missing or overlapping")

    with ZipFile(apk) as archive:
        names = archive.namelist()
        require(not any(name.lower().endswith((".jks", ".keystore", ".p12", ".pem", ".apk", ".apks"))
                        for name in names), "unexpected signing material or embedded application")
        assets = {"course-schedule-LICENSE.txt": "main", "calendar.json": "main", "kb_demo.json": "debug"}
        for name, variant in assets.items():
            expected = ROOT / "schedule" / "src" / variant / "assets" / name
            require(archive.read("assets/" + name) == expected.read_bytes(), "asset mismatch for " + name)
        icons = [name for name in names if re.fullmatch(r"res/mipmap[^/]*/ic_launcher(_round)?\.xml", name)]
        require({Path(icon).stem for icon in icons} == {"ic_launcher", "ic_launcher_round"},
                "missing launcher or round icon")
        for icon in icons:
            tree = dump("xmltree", "--file", icon)
            require(all("E: " + key in tree for key in ("adaptive-icon", "foreground", "background", "monochrome")),
                    "incomplete adaptive icon " + icon)
    return {
        "package": DEBUG_PACKAGE, "versionCode": int(version[2]), "versionName": version[3],
        "label": labels.pop(), "launcher": launcher[0], "widgetProviders": widgets,
        "abis": ["arm64-v8a", "x86_64"], "signatureV2": True, "adaptiveIcons": icons,
        "licenseSha256": hashlib.sha256((ROOT / "schedule/src/main/assets/course-schedule-LICENSE.txt").read_bytes()).hexdigest(),
        "sizeBytes": apk.stat().st_size, "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "localDebugSourceSha256": source_digest(),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?", default=DEFAULT_APK)
    parser.add_argument("--tools", type=Path, default=Path(os.environ.get("ANDROID_HOME", "")) /
                        "build-tools" / "37.0.0")
    args = parser.parse_args()
    print(json.dumps(verify(args.apk, args.tools), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (BadZipFile, KeyError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"USST debug APK check failed: {exc}")
