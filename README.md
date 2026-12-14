# 畅课 Lite（TronClass Lite）v2.0.1

轻量、纯净、直连学校服务器的原生 Android **TronClass（一网畅学）** 客户端，使用 **Kotlin + Jetpack Compose** 从零构建，仅保留高频刚需的课堂功能，无广告与冗余模块，不经过任何自建中转服务器。

> **签到修复进度**：v2.0.1 已落地 Wave 1 签到修复（见下方「更新日志」），针对「无法秒刷新、有时刷不出来、刷出来也签不上」等问题；与原版 2.16.2 的差异分析与后续分级修复清单见 [亟需解决.md](./亟需解决.md)。

## 安装包下载

| 安装包 | 说明 | 位置 |
| --- | --- | --- |
| **畅课 Lite v2.0.2**（推荐） | 修复刷新、会话隔离与安装包校验，原证书签名、可覆盖 v2.0.1 | [GitHub Release v2.0.2](../../releases/tag/v2.0.2) |
| **畅课 Lite v2.0.1**（历史版本） | 精简原生重构版，arm64-v8a，v2/v3 签名，可直接覆盖安装 v2.0.0 | [releases/TronClass-Lite-2.0.1.apk](releases/TronClass-Lite-2.0.1.apk) |
| 畅课 Lite v2.0.0（历史版本） | 已归档至 GitHub Release | [GitHub Releases v2.0.0](../../releases/tag/v2.0.0) |
| **原版未加密 TronClass 2.16.2**（34 MB） | Google Play 原版分包归档（未加壳），供参考与研究使用 | [original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks](original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks) |

> GitHub 更新清单：[最新 Release 的 latest.json](../../releases/latest/download/latest.json)。仓库 [latest.json](latest.json) 为自托管渠道现有清单，未随 GitHub 发版自动切换。
>
> v2.0.1 SHA-256：`b9d77beedcd8135c1e39e8c5ab6560a3abe9e409038e7d99655613ad2a67844a`

## 更新日志

### v2.0.1（2026-12-10）— Wave 1 签到修复

- 数字口令与自主签到自动补齐 `deviceId`，修复部分课程签不上。
- 二维码签到对齐原版紧凑编码解析，并支持对象形式的 `data` 字段。
- 点名类型识别增加全局兜底，避免未知类型导致列表异常。
- 蓝牙雷达签到直读 `/lite` 接口，三态 `useBeacon` 防误判，修复 Android 12+ 蓝牙权限与提交守卫。
- 手动刷新不再丢弃结果，新增全学期逐课兜底扫描，解决「刷不出点名」。
- 前台全页面轮询，切回应用（`ON_RESUME`）立即刷新。
- 会话过期正确上抛并引导重新登录，签到错误码提示与原版对齐。

### v2.0.0（2026-11-27）

- 首个原生重构版本，详见 [GitHub Releases v2.0.0](../../releases/tag/v2.0.0)。

## 核心功能

- **实时点名与扫码签到**
  - 并行监测 `/api/radar/rollcalls?api_version=1.1.0`、课表点名 `/api/timetable_rollcalls` 与单课进行中点名，支持数字口令、二维码扫描（CameraX + ML Kit）、自主签到、GPS（WGS84 → GCJ-02）与教室蓝牙广播雷达签到。
  - 零闪烁刷新列表与悬浮覆盖式扫码转场（`TextureView` 合成层渲染，关闭不闪屏）。
- **待办作业与提交管理**
  - 支持多文档选择器（SAF）上传附件、保存草稿、正式提交前二次确认弹窗，以及允许撤回范围内的提交撤回。
- **原生附件预览与下载**
  - 内置原生 `PdfRenderer` 分页预览与高清图片预览，支持任意倍率放大后的二维自由拖拽、惯性滑动与双击缩放。
  - 一键下载至系统 `Download/TronClassLite/` 并调起外部应用打开。
- **课程全景空间**
  - 按「温润纸感 × 液态玻璃（Warm Editorial Glass）」重构三栏悬浮 Dock（**签到 / 作业 / 课程**），支持与 `HorizontalPager` 1:1 跟手联动、级联果冻弹性滚动与左滑跟手返回。
  - 课程内整合 2×3 Bento 模块矩阵：**章节课件**（可折叠分组与类型筛选）、**测试**（含随堂测试与免密内置网页作答）、**讨论**（发新帖、点赞、富文本图文、即时回复）、**问卷互动**、**公告**（支持富文本插图与图片附件缩略图）、**点名记录**（精准个人考勤统计：已签到 / 迟到 / 早退 / 请假 / 缺勤）。
- **应用内版本检查与升级**
  - 启动静默检测或设置页手动检查 `latest.json` / GitHub Releases，支持下载进度条、SHA-256 校验与一键调起系统安装器。

应用内更新源及全部跳转均须使用 HTTPS。自托管清单应提供 APK 的 64 位十六进制 `sha256`；GitHub Releases API 使用对应 APK 附件的 `digest`，而非发布页面。缺少摘要或 APK 不明确时不会下载；安装前再次核对摘要、包名、当前签名和递增版本，不再提供绕过应用校验的浏览器下载按钮。Debug 包不能直接覆盖正式包。

## 本地构建

开发前可查阅[开发规范与详细接口调用指南](docs/DEVELOPMENT_AND_API_GUIDE.md)，了解项目结构、会话管理、接口参数与验证流程。

JDK 17，Android SDK Platform 37.0、Build Tools 37.0.0。Debug 使用独立包名，无需正式签名配置；PR 只读验证，不会发布。

```bash
sdkmanager 'platforms;android-37.0' 'build-tools;37.0.0'
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 scripts/verify_release.py latest.json releases
```

## 正式发布

1. 在可信构建机配置**原 Lite 签名证书对应的私钥**。使用下表环境变量，或仅写入用户级 Gradle 属性（环境变量优先）。不要写入仓库、命令行、PR、日志或聊天。旧的隐式路径和内置签名值不再使用；移除源码常量不会改变历史记录或轮换凭据。

   | 环境变量 | 用户级 Gradle 属性 |
   | --- | --- |
   | `TRONCLASS_KEYSTORE` | `tronclass.keystore` |
   | `TRONCLASS_STORE_PASSWORD` | `tronclass.storePassword` |
   | `TRONCLASS_KEY_ALIAS` | `tronclass.keyAlias` |
   | `TRONCLASS_KEY_PASSWORD` | `tronclass.keyPassword` |

2. 保存上一版清单副本，递增 `app/build.gradle.kts` 的版本号及版本名。通过上面的测试后运行 `./gradlew --no-daemon :app:assembleRelease`。缺少签名配置时不得用 debug 包、无签名包或新密钥替代。
3. 将签名包命名为 `releases/TronClass-Lite-<versionName>.apk`，更新 `latest.json` 的版本、HTTPS 地址、文件 SHA-256、日期、说明及 `force`；执行 `python3 scripts/verify_release.py latest.json releases --previous /path/to/previous.json`。脚本以 `ANDROID_HOME` 定位 Build Tools，也可传 `--tools`。它会验证版本递增、包名、ABI、签名方案及与 v2.0.1 的证书连续性，不执行签名或上传。
4. 只发 GitHub 时，将 `downloadUrl` 指向该版本的 GitHub Release APK 附件固定链接，同时上传验过的 APK 与对应的 `latest.json`。更新本页下载链接、摘要和日志。发布后重新下载附件并复核 SHA-256，不动自托管站点；默认自托管源不会因此自动更新。自托管清单应在单独部署并验包后才切换。
5. 设备测试：从旧版覆盖安装并检查启动；关闭未知来源安装权限后重试更新；拒绝或在请求过程中撤回定位权限，确认请求安全结束，不返回缓存位置。
