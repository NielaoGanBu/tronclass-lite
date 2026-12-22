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


def source_digest(variant="debug"):
    """Digest of local bytes and POSIX paths, to identify the working tree used for a run."""
    files = [ROOT / path for path in (
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
        "gradle/wrapper/gradle-wrapper.properties", "app/build.gradle.kts", "schedule/build.gradle.kts",
    )]
    if variant == "beta":
        files.extend((ROOT / "app/proguard-rules.pro", ROOT / "app/proguard-beta.pro"))
    modules = ["app", "schedule", "wallet-sdk"]
    files.extend((ROOT / "wallet-sdk/build.gradle.kts", ROOT / "wallet-sdk/consumer-rules.pro"))
    adapter = ROOT / "schedule/src/walletSdk"
    files.extend(p for p in adapter.rglob("*") if p.is_file())
    for module in modules:
        for source_set in ("main", variant if module == "app" or variant == "debug" else "release"):
            files.extend(p for p in (ROOT / module / "src" / source_set).rglob("*") if p.is_file())
    digest = hashlib.sha256()
    for path in sorted(files, key=lambda p: p.relative_to(ROOT).as_posix()):
        digest.update(path.relative_to(ROOT).as_posix().encode("utf-8") + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def verify(apk, tools, unsigned_beta=False, *, isolated=False):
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
    require(wallet_sdk and "com.eg.android.AlipayGphone" in manifest,
            "the in-app Alipay login and recharge SDK must be present")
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
        require(not any(name.lower().endswith((".jks", ".keystore", ".p12", ".pfx", ".key", ".pem", ".crt", ".der", ".apk", ".apks",
                                               ".usst", ".dpapi", ".auth", ".sqlite", ".env"))
                        for name in names), "unexpected signing material or embedded application")
        require(archive.testzip() is None, "damaged APK entry")
        assets = {"course-schedule-LICENSE.txt": "main", "calendar.json": "main"}
        for notice in ("whxinna-kmp-LICENSE.txt", "whxinna-kmp-DISCLAIMER.md"):
            require("assets/" + notice in names, "missing " + notice)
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
                for symbol in (b"Lcom/alipay/sdk/app/PayTask;", b"Lcom/alipay/sdk/app/AuthTask;",
                               b"Ltop/nyqking/wallet/WalletController;", b"Ltop/nyqking/wallet/WhxinnaWalletAccess;",
                               b"Lcom/whxinna/kmp/network/WhxinnaApi;", b"Lcom/whxinna/kmp/crypto/WhxinnaSigner;",
                               "登录住理".encode(), "支付宝授权登录住理".encode(), "自定义金额（元）".encode(),
                               "确认并前往支付宝".encode(), "充值已到账".encode()):
                    require(any(symbol in data for data in dex), "missing in-app wallet symbol: " + symbol.decode())
                test_markers = (b"ZhuliConnectedCampusUiTest", b"NOT-A-PAYMENT", b"synthetic-ledger")
                require(not any(marker in data for marker in test_markers for data in dex),
                        "test wallet implementation found in beta DEX")
                require(not any(re.search(br"-----BEGIN (?:EC |RSA |ENCRYPTED )?PRIVATE KEY-----", data) for data in dex),
                        "unexpected private key block in beta DEX")
                required = ("https://ssgl.usst.edu.cn/api/Voucher/GetDormElectricityFees", "/v1/challenge", "/v1/enroll",
                            "usst-dorm-v1:", "AndroidKeyStore", "com.whxinna.userplatform", "SurplusKTMoney", "SurplusZMMoney",
                            "https://pm.whxinna.com", "/webapi/oauth/login", "/webapi/v1/staff/wallet",
                            "/webapi/v1/recharge/list_recharge_quota", "/webapi/v1/recharge/createorder")
                require(all(any(text.encode() in data for data in dex) for text in required), "missing campus protocol")
                if int(version[2]) >= 314:
                    # 公开作者链接不同于个人中转配置。验收固定公开路径，不豁免同域的任意服务。
                    for expected in ("https://blog.nyqking.top/", "https://proj.knie.dev/", "nielaoganbu@163.com",
                                     "https://blog.nyqking.top/usst-notices/v1/", "public_announcements",
                                     "usst_selection_open", "自主选课", "预排课表", "消息中心"):
                        require(any(expected.encode() in data for data in dex), "missing public feature: " + expected)
                    for token in (b"/notice-admin/", b"NOTICE_ADMIN_ORIGIN", b"/dorm-admin/", b"admin.auth",
                                  b"SelectionCampusUiTest", b"NoticeLoopbackTest", b"console.example.invalid"):
                        require(not any(token in data for data in dex), "unexpected admin or fixture reference")
                    require("top.nyqking.kb.SelectionReceiver" in manifest and
                            "top.nyqking.tronclasslite.data.NoticeJob" in manifest,
                            "missing selection or notice delivery component")
                if int(version[2]) >= 315:
                    for expected in ("扫码洗浴", "确认开水", "结束用水", "核对用水订单", "查看并结束",
                                     "/webapi/v1/device/get_by_id", "/webapi/v1/device_chargerule/get",
                                     "/webapi/v1/staff/query_pay_method", "/webapi/v1/consume/get_staff_consumeing",
                                     "/webapi/v1/consume/create_order", "/webapi/v1/consume/remote_end_order",
                                     "/webapi/v1/staff/get_bill_detail_by_id", "zhuli_water_pending"):
                        require(any(expected.encode() in data for data in dex), "missing water control: " + expected)
                    for token in (b"BathCampusUiTest", b"BathFixture", b"water-synthetic-", b"/consume/force_end_order",
                                  b"/consume/ble/start_consume_response", b"/staff/request_agreement"):
                        require(not any(token in data for data in dex), "unexpected water fixture or control path")
                digest = "" if isolated else os.environ.get("USST_RELAY_DIGEST", "").strip()
                if digest:
                    require(re.fullmatch("[0-9a-f]{64}", digest) and any(digest.encode() in data for data in dex),
                            "missing relay profile digest")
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
            "localBetaSourceSha256": source_digest("beta")}
           if unsigned_beta else {"localDebugSourceSha256": source_digest()}),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?")
    parser.add_argument("--unsigned-beta", action="store_true", help="Check the unsigned arm64 beta before signing.")
    parser.add_argument("--isolated", action="store_true", help="Do not access an external relay digest in local checks.")
    parser.add_argument("--tools", type=Path, default=Path(os.environ.get("ANDROID_HOME", "")) /
                        "build-tools" / "37.0.0")
    args = parser.parse_args()
    apk = args.apk or (BETA_APK if args.unsigned_beta else DEFAULT_APK)
    print(json.dumps(verify(apk, args.tools, args.unsigned_beta, isolated=args.isolated), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (BadZipFile, KeyError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"USST APK check failed: {exc}")
