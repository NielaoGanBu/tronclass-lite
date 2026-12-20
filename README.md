# 上理助手

面向上海理工大学的原生 Android 应用。学校统一身份认证后，默认打开「今天」，下一节课、正在进行的点名、最近一项作业截止时间和考试都在同一页。点按底栏、拖动或左右滑动即可切换 **今天、课表、学习、校园**。四个一级页都能从顶栏直接签到。

**[下载上理助手 v3.0.0 正式版](https://github.com/NielaoGanBu/tronclass-lite/releases/download/v3.0.0/TronClass-Lite-3.0.0.apk)** · [发布说明与校验文件](https://github.com/NielaoGanBu/tronclass-lite/releases/tag/v3.0.0)

支持 Android 8.0 及以上的 ARM64 手机，版本码 312。沿用畅课 Lite 正式包名和签名，可从 v2.3.0 覆盖升级。内测版使用独立包名，两者可以并存，数据不会自动迁移。请先备份本地课表和待办。

查看[应用内住理钱包说明](docs/usst/beta6/README.md)、[宿舍电费与校园功能说明](docs/usst/beta4/README.md)、[历史界面预览](docs/usst/beta4/preview.html)和[集成记录](docs/usst/README.md)。

- 使用学校 WebView 完成认证，畅课和教务分别直连学校。应用复用校方会话，无需在应用内另填教务账号密码。若学校要求验证码或会话已失效，再由校方页面确认。
- 有本机缓存时可以离线查看课表、考试、成绩和个人待办。旧版上理课表备份可以从登录页右上角菜单恢复。导出的 JSON 可能含学号和成绩，请妥善保管。
- 原生整合 [NielaoGanBu/course-schedule 上理版 2.7.2](https://github.com/NielaoGanBu/course-schedule/tree/b96fd934a60543f14a85ebb52361a64848003a69)，保留 [MIT 许可](schedule/src/main/assets/course-schedule-LICENSE.txt)。公共校历与分享网页沿用 `kb.nyqking.top`。

## 核心功能

- **今天与周课表**
  - 查看上课时间、教室、调休及考试安排，支持手动加课、单次调课、停课、备忘和个人待办。能明确匹配当前教学班时，可从课表直达畅课详情。
  - 在「校园」查询成绩、试算绩点、查空教室、与同学对比空闲时间，也可生成分享链接、二维码及课表壁纸。
- **宿舍电费与空调费**
  - 在「校园」首屏点「查询余额」或「刷新电费」，同时查看照明和空调各自的余额、剩余度数和更新时间。首次使用需要同步教务课表核实学号。无需填学号、宿舍或房间号。
  - 公开正式包默认直连，未内置私人校外通道。个人内测版在校外直连失败时点「申请校外查询」，与管理员核对设备指纹后即可免填码接入。管理员批准后，前台会继续查询。手机无需安装 Tailscale 或导入证书。保留一次性配对码和自有服务手动配置。学校认证仍在校方页面完成，读数仅保留本人最近一次有效结果和查询时间。
- **住理生活 · 登录、余额查询、充值与扫码关联**
  - 在「校园 → 宿舍生活」可使用住理手机号和密码登录，也可以选择支付宝授权登录；首次登录可在卡片内用短信验证码或原住理密码绑定手机号，再选择要使用的学校项目。整个授权流程不需跳转住理应用。
  - 连接后实时显示住理账户的可用余额、补贴、代金券、冻结金额与查询时间，可随时刷新。学校登录只决定本机账号隔离，学校 Cookie、学号、密码不会发送给住理。
  - 点「充值」可查看并选择住理服务下发的固定档位，也可输入自定义金额；二次确认后在本应用内拉起支付宝收银台。支付结果只用住理同一笔订单的回执核实，到账后重新读取真实余额，不按本机账单推算。完整流程、错误边界和上游协议限制见 [beta6 说明](docs/usst/beta6/README.md)。
  - 扫描水控设备二维码或输入设备编号，核对位置后可在本机关联常用设备。扫码不触发开水或扣费，实际码格式以设备为准。
  - 住理会话与学校登录相互独立，使用 AndroidKeyStore 保护的 AES-256-GCM 加密保存，退出学校、切换账号或退出住理时清除。手动记余额、截图 OCR 与本地收支记录仍保留，永远标为“本机记录 / 非实时”，不会冒充实时余额。
- **提醒与桌面**
  - 可按需启用课前提醒、重要课程强提醒、上课勿扰和日历同步。提供 10 个桌面组件与下一节课快捷磁贴。
- **实时点名与扫码签到**
  - 并行监测 `/api/radar/rollcalls?api_version=1.1.0`、课表点名 `/api/timetable_rollcalls` 与单课进行中点名，支持数字口令、二维码扫描（CameraX + ML Kit）、自主签到、GPS（WGS84 → GCJ-02）与教室蓝牙广播雷达签到。
  - 零闪烁刷新列表与悬浮覆盖式扫码转场（`TextureView` 合成层渲染，关闭不闪屏）。
- **待办作业与提交管理**
  - 支持多文档选择器（SAF）上传附件、保存草稿、正式提交前二次确认弹窗，以及允许撤回范围内的提交撤回。
- **原生附件预览与下载**
  - 内置原生 `PdfRenderer` 分页预览与高清图片预览，支持任意倍率放大后的二维自由拖拽、惯性滑动与双击缩放。
  - 一键下载至系统 `Download/上理助手/` 并调起外部应用打开。
- **课程全景空间**
  - 从「今天」点「课程与课件」，或在「学习」顶栏切换「作业」「课程」。课程可切换列表和方块视图、调整卡片顺序和配色。点击封面放大进入详情，刷新、加载失败及重试时保持头图位置。
  - 课程内整合 2×3 Bento 模块矩阵：**章节课件**（可折叠分组与类型筛选）、**测试**（含随堂测试与免密内置网页作答）、**讨论**（发新帖、点赞、富文本图文、即时回复）、**问卷互动**、**公告**（支持富文本插图与图片附件缩略图）、**点名记录**（精准个人考勤统计：已签到 / 迟到 / 早退 / 请假 / 缺勤）。
- **应用内版本检查与升级**
  - 启动静默检测或设置页手动检查 `latest.json` / GitHub Releases，支持下载进度条、SHA-256 校验与一键调起系统安装器。

应用内更新源及全部跳转均须使用 HTTPS。自托管清单应提供 APK 的 64 位十六进制 `sha256`；GitHub Releases API 使用对应 APK 附件的 `digest`，而非发布页面。缺少摘要或 APK 不明确时不会下载；安装前再次核对摘要、包名、当前签名和递增版本，不再提供绕过应用校验的浏览器下载按钮。Debug 包不能直接覆盖正式包。

## 本地构建

开发前可查阅[当前 beta6 钱包说明](docs/usst/beta6/README.md)、[宿舍电费与历史校园功能说明](docs/usst/beta4/README.md)、[私有接入与回环验证](deploy/usst-dorm/README.md)和[原畅课接口指南](docs/DEVELOPMENT_AND_API_GUIDE.md)。

JDK 17，Android SDK Platform 37.0、Build Tools 37.0.0。Debug 使用独立包名，无需正式签名配置；PR 只读验证，不会发布。

```bash
sdkmanager 'platforms;android-37.0' 'build-tools;37.0.0'
./gradlew --no-daemon :wallet-sdk:testDebugUnitTest :app:testDebugUnitTest :schedule:testDebugUnitTest
./gradlew --no-daemon -PcampusUiTests=true :app:testDebugUnitTest :schedule:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug :schedule:lintDebug :wallet-sdk:lintDebug :app:assembleDebug
python3 scripts/verify_campus_apk.py
python3 scripts/verify_release.py latest.json releases
```

`:wallet-sdk`、支付宝 SDK 和真实住理提供方默认编入 Debug/Beta，无需额外属性。Debug APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。安装后可在登录页右上角选择「加载演示数据」查看离线教务功能；真实签到、作业与住理资金操作仍需要各自会话。

测试版使用 `./gradlew :app:assembleBeta`，用 `python3 scripts/verify_campus_apk.py --unsigned-beta` 离线检查签名前的包体。输出文件为 `app/build/outputs/apk/beta/app-beta-unsigned.apk`，需由维护者签名后才能安装。本次 beta.6 的[本机已签名交付包与验签记录](docs/usst/beta6/README.md)使用与官方 beta5 相同的证书。个人内测版构建仅使用 `USST_RELAY_DIGEST` 校验单独配置的目标，详见 [Beta 12 配置说明](docs/usst/beta12/README.md)。

## 正式发布

历史安装包文件名、签名配置名和更新协议继续使用 Lite 标识，保证旧版本可识别后续更新。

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

## 畅课 Lite 历史安装包

下列版本只包含早期畅课功能。历史签到修复见[差异记录](./亟需解决.md)。

| 安装包 | 说明 | 位置 |
| --- | --- | --- |
| **畅课 Lite v2.0.2**（历史版本） | 修复刷新、会话隔离与安装包校验，原证书签名、可覆盖 v2.0.1 | [GitHub Release v2.0.2](../../releases/tag/v2.0.2) |
| **畅课 Lite v2.0.1**（历史版本） | 精简原生重构版，arm64-v8a，v2/v3 签名，可直接覆盖安装 v2.0.0 | [releases/TronClass-Lite-2.0.1.apk](releases/TronClass-Lite-2.0.1.apk) |
| 畅课 Lite v2.0.0（历史版本） | 已归档至 GitHub Release | [GitHub Releases v2.0.0](../../releases/tag/v2.0.0) |
| **原版未加密 TronClass 2.16.2**（34 MB） | Google Play 原版分包归档（未加壳），供参考与研究使用 | [original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks](original/TronClass-暢課-行動化數位學習互動平台_2.16.2_apkcube.apks) |

> GitHub 更新清单：[最新 Release 的 latest.json](../../releases/latest/download/latest.json)。仓库 [latest.json](latest.json) 为自托管渠道现有清单，未随 GitHub 发版自动切换。
>
> v2.0.1 SHA-256：`b9d77beedcd8135c1e39e8c5ab6560a3abe9e409038e7d99655613ad2a67844a`

## 畅课 Lite 历史更新日志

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
