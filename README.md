# 畅课 Lite（TronClass Lite）v2.0.1

轻量、纯净、直连学校服务器的原生 Android **TronClass（一网畅学）** 客户端，使用 **Kotlin + Jetpack Compose** 从零构建，仅保留高频刚需的课堂功能，无广告与冗余模块，不经过任何自建中转服务器。

> **签到修复进度**：v2.0.1 已落地 Wave 1 签到修复（见下方「更新日志」），针对「无法秒刷新、有时刷不出来、刷出来也签不上」等问题；与原版 2.16.2 的差异分析与后续分级修复清单见 [亟需解决.md](./亟需解决.md)。

## 安装包下载

| 安装包 | 说明 | 位置 |
| --- | --- | --- |
| **畅课 Lite v2.0.1**（推荐，17 MB） | 精简原生重构版，arm64-v8a，v2/v3 签名，可直接覆盖安装 v2.0.0 | [releases/TronClass-Lite-2.0.1.apk](releases/TronClass-Lite-2.0.1.apk) |
| 畅课 Lite v2.0.0（历史版本） | 已归档至 GitHub Release | [GitHub Releases v2.0.0](../../releases/tag/v2.0.0) |
| **原版未加密 TronClass 2.16.2**（34 MB） | Google Play 原版分包归档（未加壳），供参考与研究使用 | [original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks](original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks) |

> 版本更新清单：[latest.json](latest.json)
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

## 本地构建

- 环境要求：JDK 17、Android SDK（`compileSdk = 37`）

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
./gradlew assembleDebug
```

若需构建正式签名包（`assembleRelease`），可通过环境变量 `TRONCLASS_KEYSTORE`（或 Gradle 属性 `-Ptronclass.keystore=...`）指定签名证书路径，未设置时回退到仓库同级的 `../work/resign.keystore`；仓库不包含私钥文件。
