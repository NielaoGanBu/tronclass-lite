"""Verify an already signed Lite release offline. Never signs, uploads, or installs."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from urllib.parse import urlsplit


# Public certificate fingerprint, not an APK hash. Verified against Lite v2.0.1.
CERT = "04a5c995c16be76caa92ee14f7646107d98a0d902f0fae967212188f294dd390"
PACKAGE = "top.nyqking.tronclasslite"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify(manifest, directory, tools, previous):
    version = manifest["versionName"]
    code = manifest["versionCode"]
    require(re.fullmatch(r"\d+\.\d+\.\d+", version, re.ASCII), "invalid versionName")
    require(type(code) is int and code > 0, "invalid versionCode")
    if previous is not None:
        require(code > previous["versionCode"], "versionCode must increase")
        require(tuple(map(int, version.split("."))) > tuple(map(int, previous["versionName"].split("."))),
                "versionName must increase for GitHub Releases clients")
    datetime.date.fromisoformat(manifest["publishedAt"])
    require(type(manifest["force"]) is bool, "force must be boolean")
    filename = f"TronClass-Lite-{version}.apk"
    url = urlsplit(manifest["downloadUrl"])
    require(url.scheme == "https" and url.hostname and url.username is None and
            url.port != 0 and not any(c.isspace() for c in manifest["downloadUrl"]) and
            url.path.endswith("/" + filename), "expected an HTTPS URL for " + filename)
    apk = directory / filename
    require(0 < apk.stat().st_size <= 128 * 1024 * 1024, "unexpected APK size")
    require(hashlib.sha256(apk.read_bytes()).hexdigest() == manifest["sha256"], "APK SHA-256 mismatch")
    signing = subprocess.check_output(
        [tools / "apksigner", "verify", "--verbose", "--print-certs", apk], text=True
    )
    for scheme in ("v2", "v3"):
        require(re.search(rf"^Verified using {scheme} scheme .*: true$", signing, re.M),
                f"missing {scheme} signature")
    fingerprints = re.findall(r"^.*(?:Signer|signer)[^:]*:?\s*certificate SHA-256 digest: (\w+)$", signing, re.M)
    require(fingerprints == [CERT], "not signed with the Lite release certificate")
    badging = subprocess.check_output([tools / "aapt2", "dump", "badging", apk], text=True)
    require(badging.startswith(f"package: name='{PACKAGE}' versionCode='{code}' versionName='{version}'"),
            "manifest and APK package/version mismatch")
    require("application-debuggable" not in badging.splitlines(), "debuggable package")
    require("native-code: 'arm64-v8a'" in badging.splitlines(), "unexpected ABI")
    print(f"Verified {filename} ({code}), SHA-256 {manifest['sha256']}, Lite v2/v3 signature")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("directory", type=Path, help="directory containing the versioned Lite APK")
    parser.add_argument("--previous", type=Path, help="previous published manifest during release preparation")
    parser.add_argument("--tools", type=Path, default=Path(os.environ.get("ANDROID_HOME", "")) /
                        "build-tools" / "37.0.0")
    args = parser.parse_args()
    verify(json.loads(args.manifest.read_text(encoding="utf-8")), args.directory, args.tools,
           json.loads(args.previous.read_text(encoding="utf-8")) if args.previous else None)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, TypeError, KeyError, subprocess.CalledProcessError) as exc:
        sys.exit(f"Release check failed: {exc}")
