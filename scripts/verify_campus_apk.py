"""Check a USST debug APK or an unsigned beta offline. Does not install, sign or publish."""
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
BETA_APK = ROOT / "app/build/outputs/apk/beta/app-beta-unsigned.apk"


def source_digest(variant="debug", wallet_sdk=False):
    """Digest of local bytes and POSIX paths, to identify the working tree used for a run."""
    files = [ROOT / path for path in (
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
        "gradle/wrapper/gradle-wrapper.properties", "app/build.gradle.kts", "schedule/build.gradle.kts",
    )]
    if variant == "beta":
        files.extend((ROOT / "app/proguard-rules.pro", ROOT / "app/proguard-beta.pro"))
    modules = ["app", "schedule"]
    if wallet_sdk:
        modules.append("wallet-sdk")
        files.extend((ROOT / "wallet-sdk/build.gradle.kts", ROOT / "wallet-sdk/consumer-rules.pro"))
    adapter = ROOT / "schedule/src" / ("walletSdk" if wallet_sdk else "walletLocal")
    files.extend(p for p in adapter.rglob("*") if p.is_file())
    for module in modules:
        for source_set in ("main", variant if module == "app" or variant == "debug" else "release"):
            files.extend(p for p in (ROOT / module / "src" / source_set).rglob("*") if p.is_file())
    digest = hashlib.sha256()
    for path in sorted(files, key=lambda p: p.relative_to(ROOT).as_posix()):
        digest.update(path.relative_to(ROOT).as_posix().encode("utf-8") + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def verify(apk, tools, unsigned_beta=False, expected_wallet_sdk=None):
    def dump(kind, *args):
        return subprocess.check_output(
            [tools / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", kind, apk, *args],
            encoding="utf-8",
        )

    signing = subprocess.run(
        ["java", "-jar", tools / "lib/apksigner.jar", "verify", "--verbose", apk],
        capture_output=True, encoding="utf-8",
    )
    if unsigned_beta:
        require(signing.returncode != 0 and "Missing META-INF/MANIFEST.MF" in signing.stderr,
                "expected an unsigned APK without a JAR manifest")
        subprocess.run([tools / ("zipalign.exe" if os.name == "nt" else "zipalign"),
                        "-c", "-P", "16", "4", apk], check=True)
    else:
        signing.check_returncode()
        require(re.search(r"^Verified using v2 scheme .*: true$", signing.stdout, re.M), "missing APK v2 signature")
    info = dump("badging")
    version = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info)
    package = PACKAGE + ".beta" if unsigned_beta else DEBUG_PACKAGE
    require(version and version[1] == package and ("application-debuggable" in info.splitlines()) != unsigned_beta,
            "wrong package or debug flag")
    if unsigned_beta:
        require(re.fullmatch(r"\d+\.\d+\.\d+-beta\.\d+", version[3]), "expected a beta version")
    labels = set(re.findall(r"^application-label[^:]*:'([^']*)'", info, re.M))
    require(labels == {"上理助手"}, "unexpected app label")
    abis = ["arm64-v8a"] if unsigned_beta else ["arm64-v8a", "x86_64"]
    require("native-code: " + " ".join(repr(abi) for abi in abis) in info.splitlines(), "unexpected ABIs")
    launcher = re.findall(r"^launchable-activity: name='([^']+)'", info, re.M)
    manifest = dump("xmltree", "--file", "AndroidManifest.xml")
    wallet_sdk = "com.alipay.sdk.app.H5PayActivity" in manifest
    if expected_wallet_sdk is not None:
        require(wallet_sdk == expected_wallet_sdk, "unexpected wallet SDK build mode")
    require(("com.eg.android.AlipayGphone" in manifest) == wallet_sdk,
            "inconsistent wallet SDK package visibility")
    require(launcher == [PACKAGE + ".MainActivity"] and
            manifest.count('="android.intent.category.LAUNCHER"') == 1, "expected one host launcher")
    require("ScheduleActivity" not in manifest, "found a second schedule activity")
    widgets = manifest.count('="android.appwidget.provider"')
    require(widgets == 10, "expected ten widget providers")
    providers = re.findall(r':authorities\([^)]*\)="([^"]+)"', manifest)
    require(len(providers) == len(set(providers)) and
            {package + ".fileprovider", package + ".schedule.exports"}.issubset(providers),
            "file provider authorities missing or overlapping")

    with ZipFile(apk) as archive:
        names = archive.namelist()
        require(not any(name.lower().endswith((".jks", ".keystore", ".p12", ".pfx", ".key", ".pem", ".crt", ".der", ".apk", ".apks"))
                        for name in names), "unexpected signing material or embedded application")
        require(archive.testzip() is None, "damaged APK entry")
        assets = {"course-schedule-LICENSE.txt": "main", "calendar.json": "main"}
        for notice in ("whxinna-kmp-LICENSE.txt", "whxinna-kmp-DISCLAIMER.md"):
            require(("assets/" + notice in names) == wallet_sdk, "unexpected or missing " + notice)
            if wallet_sdk:
                original = ROOT / "wallet-sdk/src/main/assets" / notice
                require(archive.read("assets/" + notice) == original.read_bytes(), "asset mismatch for " + notice)
        relay_checked = False
        if unsigned_beta:
            require("assets/kb_demo.json" not in names and "androidx.activity.ComponentActivity" not in manifest,
                    "test-only assets or activity in beta")
            require(not any(re.fullmatch(r"META-INF/.*\.(SF|RSA|DSA|EC)", name, re.I) for name in names),
                    "unexpected v1 signing material")
            with apk.open("rb") as stream:
                stream.seek(archive.start_dir - 16)
                require(stream.read(16) != b"APK Sig Block 42", "unexpected APK signing block")
            if int(version[2]) >= 303:
                require("com.whxinna.userplatform" in manifest and "android.permission.QUERY_ALL_PACKAGES" not in manifest,
                        "expected narrow Zhuli package visibility")
                require("android.permission.READ_MEDIA_IMAGES" not in manifest and "android.permission.READ_EXTERNAL_STORAGE" not in manifest,
                        "unexpected broad media permission")
                require(any("/Hani_ctc/" in name for name in names) and
                        "lib/arm64-v8a/libmlkit_google_ocr_pipeline.so" in names, "missing bundled Chinese OCR model")
                dex = [archive.read(name) for name in names if name.endswith(".dex")]
                for symbol in (b"Lcom/alipay/sdk/app/PayTask;", b"Ltop/nyqking/wallet/WalletController;",
                               b"Ltop/nyqking/wallet/AlipayCashier;", "登录住理".encode(),
                               "确认并前往支付宝".encode(), "充值已到账".encode()):
                    require(any(symbol in data for data in dex) == wallet_sdk,
                            "wallet SDK does not match manifest: " + symbol.decode())
                test_or_private = (b"ZhuliConnectedCampusUiTest", b"NOT-A-PAYMENT",
                                   b"Lcom/whxinna/kmp/network/WhxinnaApi;",
                                   b"Lcom/whxinna/kmp/crypto/WhxinnaSigner;")
                require(not any(marker in data for marker in test_or_private for data in dex),
                        "test wallet implementation or upstream private client found")
                require(not any(re.search(br"-----BEGIN (?:EC |RSA |ENCRYPTED )?PRIVATE KEY-----", data) for data in dex),
                        "unexpected private key block in beta DEX")
                required = ("https://ssgl.usst.edu.cn/api/Voucher/GetDormElectricityFees", "/v1/challenge", "/v1/enroll",
                            "usst-dorm-v1:", "AndroidKeyStore", "com.whxinna.userplatform", "SurplusKTMoney", "SurplusZMMoney")
                require(all(any(text.encode() in data for data in dex) for text in required), "missing campus protocol")
                host, address = (os.environ.get(key, "").strip().lower() for key in ("USST_RELAY_HOST", "USST_RELAY_IP"))
                require(bool(host) == bool(address), "supply both relay environment variables or neither")
                if host:
                    require(all(any(value.encode() + b"\x00" in data for data in dex) for value in (host, address)),
                            "expected personal beta relay parameters not found")
                    relay_checked = True
        else:
            assets["kb_demo.json"] = "debug"
        for name, variant in assets.items():
            expected = ROOT / "schedule" / "src" / variant / "assets" / name
            require(archive.read("assets/" + name) == expected.read_bytes(), "asset mismatch for " + name)
        # AAPT2 shortens paths in non-debug builds. Resolve both manifest references via the resource table.
        resources = dump("resources")
        icons = []
        for attribute, resource in (("icon", "ic_launcher"), ("roundIcon", "ic_launcher_round")):
            ref = re.search(rf":{attribute}\([^)]*\)=@(0x[0-9a-f]+)", manifest)
            require(ref, f"missing {attribute} in manifest")
            entry = re.search(rf"resource {ref[1]} mipmap/{resource}\s+\([^)]*\) \(file\) (\S+\.xml)", resources)
            require(entry and entry[1] in names, f"missing mipmap/{resource}")
            icons.append(entry[1])
        for icon in icons:
            tree = dump("xmltree", "--file", icon)
            require(all("E: " + key in tree for key in ("adaptive-icon", "foreground", "background", "monochrome")),
                    "incomplete adaptive icon " + icon)
    return {
        "package": package, "versionCode": int(version[2]), "versionName": version[3],
        "label": labels.pop(), "launcher": launcher[0], "widgetProviders": widgets,
        "abis": abis, "signatureV2": not unsigned_beta, "adaptiveIcons": icons,
        "walletSdk": wallet_sdk,
        "licenseSha256": hashlib.sha256((ROOT / "schedule/src/main/assets/course-schedule-LICENSE.txt").read_bytes()).hexdigest(),
        "sizeBytes": apk.stat().st_size, "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        **({"unsigned": True, "zipalign16KiB": True, "relayBuildParametersVerified": relay_checked,
            "localBetaSourceSha256": source_digest("beta", wallet_sdk)}
           if unsigned_beta else {"localDebugSourceSha256": source_digest(wallet_sdk=wallet_sdk)}),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?")
    parser.add_argument("--unsigned-beta", action="store_true", help="Check the unsigned arm64 beta before signing.")
    parser.add_argument("--wallet-sdk", action=argparse.BooleanOptionalAction, default=None,
                        help="Require the optional wallet SDK to be present or absent (default: auto-detect).")
    parser.add_argument("--tools", type=Path, default=Path(os.environ.get("ANDROID_HOME", "")) /
                        "build-tools" / "37.0.0")
    args = parser.parse_args()
    apk = args.apk or (BETA_APK if args.unsigned_beta else DEFAULT_APK)
    print(json.dumps(verify(apk, args.tools, args.unsigned_beta, args.wallet_sdk), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (BadZipFile, KeyError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"USST APK check failed: {exc}")
