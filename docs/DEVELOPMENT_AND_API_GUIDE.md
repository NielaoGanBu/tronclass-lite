# 开发规范与详细接口调用指南

本文按 [app/build.gradle.kts](../app/build.gradle.kts) 中的 **2.1.0（210）** 整理，核对基线为 `29d1411`。适用于修改 Android 客户端、定位请求失败和评审协议变更。所有参数的必填性、兼容字段与成功条件均指**当前客户端如何发送和判断**。学校服务端的必填校验、权限策略及网页内部协议需由校方确认。

- [第一部分　开发规范](#development) · [构建与发布](#build) · [状态和安全边界](#state) · [验证清单](#verification)
- [第二部分　详细接口调用](#api) · [网络约定](#transport) · [会话流程](#auth) · [端到端调用链](#flows) · [发布脚本的外部请求](#release-api)

## 接口速查

按 HTTP 方法和路径模板去重。应用界面可触达 **44 项固定学校请求**（含 `/user/index` 和兼容分支），另有 **5 类动态请求**，合计 **49 项原生请求**。分页、不同查询值和同一地址的不同消费方式不重复计数。WebView 的 4 个导航模板、未接入界面的 1 个封装、发布脚本调用单列。可用编号在本文搜索对应请求。

| 分组 | 固定 | 动态 | 入口 |
| --- | ---: | ---: | --- |
| [A 会话、学期、课程与待办](#auth) | 4 | 0 | `verifySession`、`HomeRefresh` |
| [B 章节、活动与完成度](#course) | 4 | 0 | `loadCourseHub`、`activityDetail` |
| [C 测试、成绩、问卷与互动](#exams) | 7 | 0 | `courseExams`、`courseQuestionnaires`、`courseInteractions` |
| [D 讨论](#forum) | 8 | 0 | `ForumCategoryScreen`、`TopicDetailScreen` |
| [E 公告](#bulletins) | 2 | 0 | `courseBulletins`、`courseBulletinDetail` |
| [F 点名与签到](#rollcall) | 10 | 0 | `todayRollcalls`、`courseRollcalls`、四种提交 |
| [G 作业与上传](#homework) | 5 | 1 | `homeworkDetail`、`uploadFile`、`submitHomework`、`retractSubmission` |
| [H 附件与图片](#files) | 4 | 2 | 转码、原件、预览 URL、富文本图 |
| [U 应用更新](#updates) | 0 | 2 | 清单、APK |

<a id="development"></a>

## 第一部分　开发规范

### 1. 代码地图

[settings.gradle.kts](../settings.gradle.kts) 只包含 `:app`。入口是一个 `ComponentActivity`，界面用 Compose，学校登录和部分作答用 WebView。原生请求直连所选学校及服务端给出的文件地址。更新源单独配置。

下文 `data/`、`ui/` 的路径相对 [app/src/main/java/top/nyqking/tronclasslite/](../app/src/main/java/top/nyqking/tronclasslite/)。文件链接对应当前分支，查找实现时优先按方法名定位。

| 位置 | 职责与修改入口 |
| --- | --- |
| [MainActivity.kt](../app/src/main/java/top/nyqking/tronclasslite/MainActivity.kt)、[ui/LiteApp.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/LiteApp.kt) | `onCreate` 创建 `Store`、启用边到边布局。`TronClassLiteRoot` 持有 `AppState`，管理会话、首页、路由、前台轮询和更新提示。 |
| [ui/LoginScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/LoginScreen.kt)、[data/Store.kt](../app/src/main/java/top/nyqking/tronclasslite/data/Store.kt)、[data/SchoolSession.kt](../app/src/main/java/top/nyqking/tronclasslite/data/SchoolSession.kt)、[data/SessionEpoch.kt](../app/src/main/java/top/nyqking/tronclasslite/data/SessionEpoch.kt) | 认证页面和 Cookie 清理、偏好及密钥、账号绑定与同源判定、会话切换时的并发保护。 |
| [data/TronClassApi.kt](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt)、[data/Models.kt](../app/src/main/java/top/nyqking/tronclasslite/data/Models.kt)、[data/Fmt.kt](../app/src/main/java/top/nyqking/tronclasslite/data/Fmt.kt) | HTTP、Gson 手工解析、聚合及文件流，业务模型，上海时区时间、富文本和状态文案。`RollcallDetail` 和两种网络异常定义在 `TronClassApi.kt`。 |
| [data/HomeRefresh.kt](../app/src/main/java/top/nyqking/tronclasslite/data/HomeRefresh.kt)、[ui/TasksScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/TasksScreen.kt)、[ui/CoursesScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/CoursesScreen.kt) | 首页快照、待办搜索与排序、学期切换、课程列表与详情六个板块。`ui/CourseCover.kt` 和 `ui/CourseCoverTitle.kt` 在本地绘制封面、清理显示标题。 |
| [ui/CourseModulesScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/CourseModulesScreen.kt)、[ui/BulletinsScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/BulletinsScreen.kt) | 讨论区、帖子、网页门户与公告详情。章节列表在 `CoursesScreen.kt` 的 `CourseDetailScreen` 中。 |
| [ui/ActivityDetailScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/ActivityDetailScreen.kt)、[ui/AttachmentPreviewDialog.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/AttachmentPreviewDialog.kt) | 活动详情、作业编辑与提交、附件行、富文本、图片和 PDF 阅读器。 |
| [ui/RollcallScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/RollcallScreen.kt)、[ui/ScanScreen.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/ScanScreen.kt) | 点名卡片和弹窗、权限、扫码确认。`data/` 下 `RollcallFeed.kt` 合并多来源，`RollcallProtocol.kt` 解释协议，`QrRollcallParser.kt` 解析扫码输入，`Locator.kt`、`BeaconScanner.kt`、`GeoCrypto.kt` 处理定位、广播与坐标转换等。 |
| [data/AppUpdater.kt](../app/src/main/java/top/nyqking/tronclasslite/data/AppUpdater.kt)、[data/UpdatePolicy.kt](../app/src/main/java/top/nyqking/tronclasslite/data/UpdatePolicy.kt)、[ui/UpdateSheet.kt](../app/src/main/java/top/nyqking/tronclasslite/ui/UpdateSheet.kt) | 清单与 APK 下载、校验规则和数据类型、安装与更新源交互。 |
| `ui/Theme.kt`、`ui/Icons.kt`、`ui/LiquidDock.kt`、`ui/Motion.kt` | `LitePalette`、Canvas 图标、三栏导航、手势动画及共用卡片和空态。 |
| [AndroidManifest.xml](../app/src/main/AndroidManifest.xml)、[res/](../app/src/main/res/) | 权限、Activity、FileProvider，启动图标、主题、深浅色和 API 27 资源、文件路径及备份排除规则。 |

`original/` 只有原版 2.16.2 分包归档。根目录的 [差异分析](../亟需解决.md) 记录历史问题和设想。`releases/` 中的 APK 与仓库 [latest.json](../latest.json) 对应 2.0.1（201）。这些文件都不决定本次编译的代码、版本或正在使用的学校接口。

<a id="build"></a>

### 2. 构建、依赖与签名

| 项目 | 当前配置 |
| --- | --- |
| 工具链 | JDK 17，Java 源与目标兼容级别 17。[Wrapper](../gradle/wrapper/gradle-wrapper.properties) 固定 Gradle 9.8.0、发行包 SHA-256 和 60000 ms 网络超时。[根构建脚本](../build.gradle.kts) 固定 Android Gradle Plugin 9.4.1、Compose 编译器插件 2.2.10。 |
| Android | `compileSdk = 37`、`targetSdk = 36`、`minSdk = 26`。CI 安装 `platforms;android-37.0` 和 `build-tools;37.0.0`。仅打包 `arm64-v8a`，调试设备须支持此 ABI。 |
| 变体 | namespace 与正式 applicationId 均为 `top.nyqking.tronclasslite`。Debug 追加 `.debug`。启用 Compose、BuildConfig，Release 关闭混淆。 |
| 界面 | Core KTX 1.17.0、Activity Compose 1.13.0、Lifecycle Runtime Compose 2.9.4。Compose BOM 2025.10.00 管理 UI、Graphics、Foundation、Animation、Material 3。 |
| 数据与设备 | Gson 2.14.0、Coroutines Android 1.11.0、CameraX camera2/lifecycle/view 1.6.1、ML Kit barcode-scanning 17.3.0。单测用 JUnit 4.13.2 与 Coroutines Test 1.11.0。 |

维护依赖时在模块脚本沿用固定版本及 Compose BOM。项目依赖仓库由 settings 集中设置为 `google()`、`mavenCentral()`，`FAIL_ON_PROJECT_REPOS` 禁止模块自设仓库。插件解析另有 `gradlePluginPortal()`。[gradle.properties](../gradle.properties) 使用 UTF-8、`-Xmx2048m`、AndroidX、非传递 R 类和 Kotlin 官方代码风格。

**正式包**需要原 Lite 证书对应的密钥。`signingValue` 优先读非空环境变量，再读对应 Gradle 属性。仅在可信机器的用户级配置中提供值。

| 环境变量 | Gradle 属性 |
| --- | --- |
| `TRONCLASS_KEYSTORE` | `tronclass.keystore` |
| `TRONCLASS_STORE_PASSWORD` | `tronclass.storePassword` |
| `TRONCLASS_KEY_ALIAS` | `tronclass.keyAlias` |
| `TRONCLASS_KEY_PASSWORD` | `tronclass.keyPassword` |

密钥库须为文件，其他三项都须存在。满足时 `:app:assembleRelease` 使用 v2/v3 签名、禁用 v1。缺配置时 `packageRelease`、`bundleRelease` 依赖的 `requireReleaseSigning` 会报错。调试、单测和 lint 无需正式凭据。不要提交 `local.properties`、密钥库或明文签名值。

按 [正式发布手册](ANDROID_RELEASE.md) 递增两个版本字段，经 PR 合入后，在 `main` 手动触发 [Publish signed Lite APK](../.github/workflows/release.yml)，输入与源码完全一致的无 `v` 版本号及公开说明。`verify → sign → publish` 锁定触发 SHA。仅 `sign` 使用 `android-release` 环境，以 `TRONCLASS_KEYSTORE_BASE64` 还原临时密钥库，传递保留一天的已验 APK。`publish` 按 artifact ID 下载并复验，核对签名阶段的摘要，创建标签和草稿，校验 APK、`latest.json`、`SHA256SUMS` 后公开。GitHub 流程不更新自托管源或仓库清单。标签或草稿创建后发生失败，按手册检查已有状态，避免覆盖。

<a id="state"></a>

### 3. 实现约定与账号边界

以下建议沿用当前代码中已有的实现与测试约束。部分详情页的错误处理与首页不同，改动时需逐一核对调用方。

- **命名与模型**。类型、Composable 用大驼峰，方法和属性用小驼峰。沿用 `data class`、`sealed interface` 和显式可空类型。协议字段保留原大小写，在解析函数中映射，例如 `use_beacon → useBeacon`。区分字段缺失、显式 `null`、`false` 和空数组。课程列表和方块视图都通过 `app.openCourse(course)` 传入完整的 `Course` 对象。`Route.CoursePage` 持有该对象，`TronClassLiteRoot` 将 `route.course` 传给 `CourseDetailScreen`。详情页以 `course.id` 为 `LaunchedEffect` 的键，调用 `loadCourseHub(course.id, course.name)` 加载数据。`Course.coverTitle()` 只用于封面排字。
- **UI 与生命周期**。`AppState.backStack` 存 `Route`，`HorizontalPager` 与 `LiquidGlassDock` 联动签到、作业、课程。扫码路由覆盖原页面。页面局部状态用 `remember`，数据加载用带业务键的 `LaunchedEffect`，点击用 `rememberCoroutineScope`。用 `DisposableEffect` 或 `AndroidView.onRelease` 释放监听、扫描器、相机和 WebView。列表数量、键和内容取同一快照。沿用 `LocalLiteColors.current`、`GlassCard`、`EmptyPlaceholder`，验证深浅色、大字和窄屏。
- **线程与取消**。`AppState` 使用 `SupervisorJob() + Dispatchers.Main.immediate`，`dispose()` 取消作用域。学校阻塞 I/O 走 `SessionEpoch.io`，更新走 `withContext(Dispatchers.IO)`。同一操作的并发任务用 `coroutineScope/async`。新增代码应先传播 `CancellationException`，再处理会话和普通错误。`runCatching` 会捕获取消及会话异常，使用前须决定能否丢失这些信号。
- **首页刷新**。`HomeRefresh` 分开管理课程、待办的 Job 和代次。切换学期只重取课程，成功后一起提交学期标签和课程。失败保留旧数据。学期改变时重置点名，点名单独检查 `rollcallGeneration`。旧请求的结果、报错与 `finally` 均须校验代次，避免清掉新请求的加载状态。更新源切换另有 `updateGeneration`。
- **错误与日志**。首页 `refreshError` 区分超时和一般失败，仅展示简短提示。部分详情页会显示异常的 `message`，学校接口也会返回服务端短消息。目前没有统一日志脱敏拦截器。建议仅记录操作名、路径模板、状态码与耗时，提交日志或截图前移除 Cookie、认证跳转查询串、账号、二维码内容、定位、广播、文件签名 URL、作业正文和密钥。
- **设备与资源**。相机和 BLE 硬件均为可选。`ScanScreen` 只分析 QR，单线程分析器配合 `AtomicBoolean` 防止重复处理，完成后关闭帧。`Locator.locate` 在有精确或粗略定位权限时优先请求 GPS，未启用 GPS 时选网络。默认超时 20 秒，仅超时且权限仍有效时尝试不足 10 分钟的最近位置。权限异常或撤权不应回退到缓存。Android 12+ 扫描需 `BLUETOOTH_SCAN`，旧版依赖精确定位，传统蓝牙声明限 API 30 及以下。

#### 本地存储与会话隔离

1. `Store` 使用私有偏好 `tronclass_lite_store`。`base_url`、`device_id`、`theme_mode`、`update_url`、`ignored_update_ver` 是站点、安装标识和偏好。`deviceId` 缺失时生成 UUID，退出账号不会重置。课程布局另存于 `course_view` 的 `grid`，默认列表。
2. WebView `CookieManager` 管理 Cookie。`school_binding_v1` 保存**预期用户 ID**的密文。`SchoolBinding.seal` 用 AndroidKeyStore 中别名 `tronclass_lite.school.v1` 的 AES-256 密钥，`AES/GCM/NoPadding`，关联数据为 `school/v1:{site}`。12 字节 IV 加上加密的 8 字节 Long 和 128 位认证标签，再编码为 Base64。学校密码和原始 Cookie 不写入这一绑定。
3. `expectedUser` 在缺少新绑定且旧 `user_id` 与非空 `cookie` 同时存在时尝试迁移有效 ID，清理 `cookie/user_id/user_name`。新绑定损坏、站点变化或密钥丢失不会回退旧明文。迁移不重新注入旧 Cookie。`allowBackup=false`，另见 [session_extraction_rules.xml](../app/src/main/res/xml/session_extraction_rules.xml) 对云备份及设备迁移的排除。
4. 组件一次只维护一个活动账号。`Store` 各实例共享进程内 `SessionEpoch`。`io` 切线程前取代次，执行前及退出时复查。`write` 在锁内检查协程活性和代次，`activate`、`clearSession` 会推进代次。这里的 `ticket` 是本地计数，和学校认证票据无关。过时请求即使返回 401 也会被转为取消。
5. `clearAccount` 清首页、点名、用户、通知和路由，`clearSession` 移除账号绑定。进入登录页后再清 WebView 存储。图片内存缓存键带代次，磁盘预览文件名只含附件与引用 ID，公共下载也会保留。切账号无法撤销已经发送的请求或已经写入的文件。新增持久化缓存时应明确隔离键和清理时机。

<a id="verification"></a>

### 4. 协作、检查与调试

建议从最新 `main` 建主题分支，PR 写明涉及的调用方、字段变化、兼容条件、验证结果和未验证项。普通 PR 和推送到 `main` 会运行只读 [Android verification](../.github/workflows/android.yml)。在仓库根目录使用 Bash、JDK 17、Python 3.11+ 及已配置 `ANDROID_HOME` 的 SDK 环境复现主要检查。仓库提供 `gradlew`，没有 `gradlew.bat`。

```bash
sdkmanager 'platforms;android-37.0' 'build-tools;37.0.0'
python3 -m unittest discover -s scripts -p 'test_github_release.py' -v
python3 scripts/verify_release.py latest.json releases
./gradlew --no-daemon --continue :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

`verify_release.py` 检查指定清单与目录中的历史签名包，使用 Build Tools 37.0.0 的 `apksigner`、`aapt2`。准备新包时另传 `--previous` 和旧清单路径检查版本递增。它不签名、不上传，也不会检查刚生成的 Debug 包。

[单测目录](../app/src/test/java/top/nyqking/tronclasslite/) 中，刷新和并发看 `HomeRefreshTest`、`SessionEpochTest`，站点与绑定看 `SchoolSessionTest`，点名看 `RollcallFeedTest`、`RollcallProtocolTest`、`QrRollcallParserTest`，更新及排版看 `UpdatePolicyTest`、`CourseCoverTitleTest`。新增协议分支优先用合成 JSON、受控协程与注入的 `fetch` 验证，避免依赖真实学校账号。

在兼容设备上调试可执行以下命令。多设备时给 `adb` 指定 `-s` 和序列号。

```bash
adb devices
adb shell getprop ro.product.cpu.abilist
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n top.nyqking.tronclasslite.debug/top.nyqking.tronclasslite.MainActivity
adb logcat
```

| 建议冒烟场景 | 应核对的行为 |
| --- | --- |
| 登录后重启、离线恢复、退出换账号或换校 | 先验证再显示私有数据。临时错误可重试。旧请求不恢复旧课程或退出新账号。 |
| 连续切学期、待办超时、前后台切换 | 标签与课程一致，待办独立。恢复前台触发静默刷新，手动刷新能替换在途点名请求。 |
| 相机拒权、二维码不匹配、定位撤权、蓝牙详情迟到 | 错误可见，扫码需确认，雷达详情加载中不能提交，需要广播时须命中当前点名。 |
| 授权测试课程中的作业、帖子、附件 | 草稿可恢复，正式提交有确认，撤回受条件控制。点赞失败回滚，转码中和下载失败有反馈。 |
| 更新源和安装器 | 无效摘要、签名或版本被拒绝，未知来源权限返回后重新校验。正式覆盖测试使用同签名旧版。 |

<a id="api"></a>

## 第二部分　详细接口调用

<a id="transport"></a>

### 5. 网络约定与接口读法

**默认规则适用于 A 至 H 各项**，特殊处理在对应条目标出。未另注的方法都属于 [data/TronClassApi.kt](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt) 的 `TronClassApi`。`GET /…` 表示 `store.baseUrl` 拼接该路径。大括号内的路径参数都必传，类型均为 `Long`，取对应资源 ID。`uid` 为当前学生 ID，`fileId` 为 `UploadFile.id`，`referenceId` 为 `UploadFile.referenceId`。动态完整地址单独注明为字符串。`courseName`、`fallbackCourseName` 等展示参数不随请求发送。

表中列出的查询项、请求头和请求体字段默认都会写入，条件发送或省略的字段另注。Query 在 URL 中均为文本，数字、布尔标记表示编码前的值。未列出的 Query、Form 和 Body 均无。除文件流外，请求体按 UTF-8 写入。响应只列客户端读取的字段。`a → b` 表示映射，`a / b` 用于说明依次取值的候选字段，只有明确标注时才跳过空串、零或空数组。

#### 5.1 站点和请求头

`Store.DEFAULT_BASE_URL` 为 `https://1906.usst.edu.cn`。`normalizeUrl` 去首尾空白、尾斜杠，空值取默认值，缺协议时补 `https://`。登录页保存前经 `SchoolSession.validSite` 检查 HTTPS、主机、无用户信息、端口省略或 1–65535、无查询和片段，路径只允许零个或多个 `/[a-zA-Z0-9_-]+` 段。`sameOrigin` 比较 HTTPS 主机（忽略大小写）和有效端口（默认 443），路径不参与同源判断。

`open` 使用 `java.net.HttpURLConnection`，没有应用层 OkHttp 客户端、拦截器链、Bearer 令牌或统一自动重试。连接超时 15 秒，默认读取 25 秒。每个请求显式关闭自动跳转，流通过 `use` 关闭，连接在 `finally` 或切换跳转时断开。

| Header | 值与发送条件 |
| --- | --- |
| `User-Agent` | `Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36` |
| `Accept` | 默认 `application/json, text/plain, */*`。`fetchBitmap` 与 `saveImageToDownloads` 覆盖，见 H。 |
| `Cookie` | 仅在从首跳至当前跳都与学校同源时，针对本跳完整 URL 从 `CookieManager.getCookie` 读取，非空才附加。`verifySession` 要求非空，否则直接抛会话过期。 |
| `Referer` | 仅设置图片专用 Accept 且仍为第一方时写 `{site}/`。 |
| `Content-Type` | `jsonBody != null` 时为 `application/json; charset=utf-8`，包括撤回用的空字符串。上传文件的 PUT 另设类型。 |

允许跟随的 GET 只处理 301、302、303、307、308。最多尝试 6 个连接，按当前 URL 解析相对 `Location`，下一跳必须为 HTTPS 且无用户信息。缺 `Location` 时交调用方处理原响应。任何一跳离开学校同源后，即使回到学校也不再附加学校 Cookie。**这个检查仅约束后续跳转**。Manifest 声明 `usesCleartextTraffic=true`，服务端给出的上传、转码或富文本图片初始 URL 并未统一经过 `validSite`。更新器从首跳开始另行强制 HTTPS。

`syncSetCookies` 只在被调用且最终响应为学校同源 2xx 时，将全部 `Set-Cookie` 逐项经 `SessionEpoch.write` 写回 WebView 后 `flush`。调用点为 `apiJson`、`putExpectResult`、校验读取成功后及 `fetchBitmap`。上传二进制、缓存下载、保存附件和保存图片没有该回写步骤。

#### 5.2 返回值、失败与重试

| 读取方式 | 状态码和解析行为 |
| --- | --- |
| 默认 `apiJson` | 不跟跳转。先检查会话，再读 2xx 输入流或其他状态错误流。非 2xx 从 JSON 对象取 `message`，缺失取 `error`，长度小于 120 才展示，否则抛含状态码的 `ApiException`。2xx 空白体转为空对象。内容类型不含 `json` 且正文去前空白以 `<` 开头时检查登录表单，其余这类页面报无效数据。其他正文交 `JsonParser.parseString`。 |
| `verifySession` 内的 `read` | 不跟跳转，必须有 Cookie。除会话过期外，非 2xx 报暂时无法核实账号。2xx 均检查登录表单，按各自格式解析，成功后再同步 Cookie。 |
| `putExpectResult` | 签到专用。检查会话过期后交回 HTTP 状态和可空 JSON 对象，解析失败得到 `null`。不走默认 HTML 检测或通用非 2xx 提示。 |
| 直接 `open` | 上传、下载和图片各自判断状态，不统一转换会话错误，见 G、H。 |
| WebView、更新器 | 分别走系统网页和 `AppUpdater.get`，不继承上述学校原生请求头或状态判定。 |

`SchoolSession.expired` 仅将 **401** 或 **3xx 且 Location 的 URI 路径存在完整 `login` 或 `auth` 段**（忽略大小写）判为过期。查询串中的 `/login` 不算。`checkLoginPage` 要求正文去前置空白后以 `<` 开头，同时匹配带 `/login`、`/auth` 或 `loginForm` 的 form 开始标签及 password 输入框。普通 403、429、5xx、维护页或无关重定向本身不清账号。手动刷新、轮询、用户点击重试和下文的候选路径回退是不同机制。写操作失败后应先核实服务端状态，避免重复提交。

`TronClassApi.kt` 中，`str` 读取 primitive 的字符串值。`lng` 和 `int` 在字段缺失、值为 JSON `null` 或非 primitive 时返回 0。空字符串 `""` 仍会分别调用 `asLong` 和 `asInt`，可能抛出转换异常。`RollcallProtocol.kt` 中的 `lng` 则用 `runCatching` 捕获转换异常，失败时返回 `0L`。

`TronClassApi.kt` 中的 `lngOrNull` 只保留正值，`bool` 默认 false，`arr` 缺失或类型不符返回空数组。`HomeRefresh.kt` 的 `requireRows` 更严格，根对象必须有指定数组，非空数组至少有一项是对象。`homeRows` 进一步要求非空对象集合中有可转为正 Long 的 `id`，跳过无效项，同 ID 取首条。显式 `[]` 可以清空列表。

<a id="auth"></a>

### 6. A 组 · 登录、恢复与首页

#### 6.1 登录和过期的完整路径

1. **冷启动**。`ui/LiteApp.kt → AppState.start` 读取 `Store.expectedUser()`。无候选账号进入 `LoginScreen`。有候选时先调用 `verifySession(expected)` 顺序完成 A1、A2，再 `activate`、设置 `user`、`refreshAll()`。临时异常置 `restoreFailed`，保留绑定，显示重试或清除重登，期间不展示私有数据。
2. **清理和网页认证**。`ui/LoginScreen.kt → LoginScreen` 在创建登录 WebView 前调用 `WebStorage.deleteAllData()`，等待 `removeAllCookies` 回调并在 IO 线程 `flush`。清理失败显示重试。更换有效站点时先 `clearSession(normalized)`。**W1** 为 WebView `GET /login`，无客户端指定的 Query 或 Body，启用 JavaScript、DOM 存储、Cookie 和第三方 Cookie。学校页面自行处理表单和统一认证跳转。源码未固定 CAS 服务器、凭据参数或票据兑换请求。
3. **验证**。`onPageFinished` 仅在回到学校同源且路径不以 `/login`、`/auth` 开头时触发 `finishLoginCheck`，也可点「我已登录」。会检查页面可见性、WebView 实例和会话代次。通过 A1、A2 后 `prepareBinding` 刷新 Cookie 并加密 ID，`onAuthenticated` 激活、回到签到页并刷新。加密失败仍可进入本次会话，提示下次需重新登录。
4. **失效或退出**。启动恢复、首页、今日点名、雷达详情及签到提交有明确的过期分支，调用 `handleExpired` 后清账号并重新进入登录流程。登录页校验遇到过期只提示完成登录。退出走 `logout` 和本地清理，未调用单独的服务端登出接口。详情页可能仅展示异常，部分聚合分支把异常降级为空，不能假定任意请求遇到 401 都会立刻跳登录页。

#### 6.2 会话与首页接口

| 编号和请求 | 源码与参数 | 返回与边界 |
| --- | --- | --- |
| A1 `GET /api/my-semesters` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L177) · `verifySession.read` 先探测，再由 `semesters()` 在首页独立请求。校验模式必须有 Cookie。 | 校验只要求 `requireRows("semesters")`。首页用 `homeRows("semesters")`，`id`、`name`（默认“学期”）、`is_active → Semester.isActive`。合法空数组可通过探测。 |
| A2 `GET /user/index` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L177) · `verifySession.read`，必须有 Cookie。`expected` 为本地可空 Long，不随请求发出。 | `SchoolSession.profile` 在 HTML 同标签中取 `id="userId"` 与 `data-id`（两种顺序均可）。必须是正 Long，缺失报核实失败，与预期不一致抛 `SessionExpiredException`。名字优先取 `id="userName"` 之后的 `value`，再取 class 含 `user-name` 的文本，空白用“同学”，得到 `UserInfo`。 |
| A3 `POST /api/my-courses` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L213) · `courses(semesterId)`。JSON 如下。 | `homeRows("courses", seen)` 跨页去重。`pages` 为总页数，缺失、≤0 或到尾页即停，最多 10 页。任一页异常不提交半份课程列表。 |
| A4 `GET /api/todos` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L254) · `todos()`，无学期过滤参数。 | `homeRows("todo_list") → TodoItem`。读 `id,title,type,course_id,course_name,course_code,end_time,is_locked`。标题默认“待办事项”，类型默认 `homework`，课程名缩短。`TasksScreen` 本地按标题或课程名筛选，再按截止时间、ID 升序，缺截止时间用 `"9999"` 排序。点击以 `todo.id` 打开 B3。 |

A3 首次不限定学期的请求体如下。`page` 为从 1 开始的 Int，`page_size` 固定为 50，`fields` 是固定字符串，`conditions.keyword` 固定为空串。只在 `semesterId > 0` 时给 `conditions` 增加 `semester_id`，值为仅含该 ID 的 Long 数组。

```json
{
  "page": 1,
  "page_size": 50,
  "fields": "id,name,display_name,course_code,department(id,name),instructors(id,name),semester_id",
  "conditions": { "keyword": "" }
}
```

`Course.id` 取记录 ID，`display_name / name` 存 `fullName`，经 `Fmt.shortCourseName` 得 `name`，`course_code → code`，`department.name → department`，`instructors[].name → instructors`，正 `semester_id → semesterId`。`HomeRefresh.loadCourses` 优先保留仍存在的目标学期，再选第一个活跃学期、首个学期，最后允许 `null`。A4 与课程链独立发起。

<a id="course"></a>

### 7. B 组 · 课程空间、章节、活动与学习进度

`ui/CoursesScreen.kt → CourseDetailScreen.load → loadCourseHub` 并行启动完成度、章节及活动、测试、讨论分类、问卷、互动、课程公告、点名记录八个任务。B1、B2 在同一个任务中依次请求，调用抛错会使整个聚合失败。其余七组各自用 `runCatching` 降级为默认统计或空列表，可能包括会话异常。最终组装 `CourseHubData`。

| 编号和请求 | 方法与用途 | 解析及边界 |
| --- | --- | --- |
| B1 `GET /api/courses/{courseId}/modules` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L333) · `courseModulesAndActivities` 先读章节 | `modules[] → Module`，读 `id,name,sort,is_hidden`，名称默认“章节”，按 `sort` 升序。非对象根或缺数组得到空集合。 |
| B2 `GET /api/courses/{courseId}/activities?sub_course_id=0` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L333) · `courseModulesAndActivities` 后读活动，Query `sub_course_id` 固定整数 0 | `activities[]` 跳过非对象和显式未发布的条目，经 `parseActivity` 映射。缺数组按空处理。 |
| B3 `GET /api/activities/{activityId}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L725) · `activityDetail` 获取单项，作业流程也复用 | 根对象直接交 `parseActivity`，课程 ID 从 `course_id` 取，课程名用调用方传值。非对象抛“读取活动详情失败”。 |
| B4 `GET /api/course/{courseId}/my-completeness` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L358) · `courseCompleteness` 读取进度，注意单数 `course` | `study_completeness` 尝试按 Double 转 Int，再按 Int 读取，限制在 0–100。`completed_result.total_activities / total_completed` 分别映射 `CourseStats.totalActivities / completedActivities`。非对象用默认统计。 |

`parseActivity → ActivityItem` 的共用映射如下。

| 响应字段 | 客户端处理 |
| --- | --- |
| `id,course_id,module_id,type,title` | 优先用调用方的正课程 ID，章节 ID 仅保留正值，类型默认空串，标题默认“学习活动”。 |
| `data.description / description`、`end_time / deadline` | 分别得到说明和截止时间。`is_closed,is_locked,submit_by_group` 控制状态。 |
| `data.mode,data.allow_retract` | 分别默认 `normal`、false。 |
| `non_submit_times,submit_times,user_submit_count,is_resubmit_open` | 分别默认 true、0、0、true，参与重交判断。`uploads[]` 见 H。 |

章节页优先排除 `exam/forum/questionnaire`，排除后为空则展示全部活动。按 `moduleId` 与未隐藏章节分组，未匹配活动可落在未分组列表。聚合还会按 ID 用活动补充缺少的测验和问卷。补讨论区时同时比对既有 `activityId` 和分类 ID。补出的分类用活动 ID 作为分类 ID。

<a id="exams"></a>

### 8. C 组 · 测试、成绩、问卷与课堂互动

`courseExams` 并发请求普通测验、成绩、随堂测试。三路各自捕获请求异常或非对象响应，缺一路仍可使用其他数据。C2 和 C3 属于同一路，C5 和 C6 也有类似回退。**首选路径返回空对象或空数组字段时，不会仅因无记录改用备用路径。**

| 编号和请求 | 方法与用途 | 响应与边界 |
| --- | --- | --- |
| C1 `GET /api/courses/{courseId}/exams` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L369) · `courseExams` 普通测验 | `exams[] → ExamItem(kind="exam")`，跳过显式未发布、非正 ID、重复 ID。按 ID 查成绩表。 |
| C2 `GET /api/course/{courseId}/exam-scores` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L369) · `courseExams` 首选成绩 | 顺序遍历 `exam_scores[]`、`scores[]`、`list[]`，同一 ID 后值覆盖前值。 |
| C3 `GET /api/courses/{courseId}/exam-scores` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L369) · `courseExams` 在 C2 取不到对象时再试复数路径 | 同 C2，仍无对象则成绩表为空。 |
| C4 `GET /api/courses/{courseId}/classroom-list` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L369) · `courseExams` 随堂测试 | `classrooms[] → ExamItem(kind="classroom_exam")`，跳过非正 ID，与 C1 共用去重集合，C1 优先。 |
| C5 `GET /api/courses/{courseId}/questionnaire-list?page=1&page_size=50` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L580) · `courseQuestionnaires`，Query 两个固定整数，仅读第一页 | 依次取首个非空 `questionnaires[]`、`list[]`，最后取 `activities[]`。跳过显式未发布项。 |
| C6 `GET /api/course/{courseId}/questionnaires` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L580) · `courseQuestionnaires` 在 C5 取不到对象时调用 | 同 C5，无分页参数，再失败返回空列表。 |
| C7 `GET /api/courses/{courseId}/interactions` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L614) · `courseInteractions` 读取课堂互动 | `interactions[]` 为空取 `list[]`。非对象根为空集合，过滤非正 ID。 |

**成绩合并**。C2/C3 取首个正 `exam_id / activity_id / id` 做键，优先非空白 `final_score`，其次非空白 `score`，按字符串保存。有分数、`submitted=true` 或 `submit_count > 0` 任一满足即标记已交。只有 C1 使用这张表。作业分数来自 G1，当前没有单独的课程总评请求。

| 对象 | 关键字段如何映射 |
| --- | --- |
| C1 普通测验 | `id,title,description / data.description,start_time,end_time / deadline,is_closed,is_started`（默认 true）。`duration` 非正时取 `limit_time`，`subjects_count` 非正时取 `subject_count`。另读 `submit_times,user_submit_count`。成绩表无分数时回退到本项 `score`。本项 `score` 和 `total_score` 均用 `takeIf { it.isNotBlank() }` 过滤，空串或纯空白映射为 `null`。成绩表标记已交、`user_submit_count > 0` 或本项 `submitted=true` 任一成立即判为已交。 |
| C4 随堂测试 | `id,title,description,start_time / created_at,end_time`。`is_closed` 为真或 `status` 为 `finish/ended` 视作关闭，`not_start` 视作未开始。`subjects` 数组长度为题数。本项 `score` 用 `takeIf { it.isNotBlank() }` 过滤，空串或纯空白映射为 `null`。已交状态只取本项 `submitted`，与分数无关。 |
| C5/C6 `QuestionnaireItem` | `id,title,description / data.description,start_time,end_time / deadline,is_closed,is_started`（默认 true）。`submitted` 或正 `user_submit_count` 表示已交，`anonymous,is_anonymous,data.anonymous` 任一为真表示匿名。 |
| C7 `InteractionItem` | `id,type,status,title,created_at / start_time,end_time / ended_at`。空白标题用 `Fmt.interactionTypeLabel(type)`。`status` 转小写后为 `start/in_progress/ongoing` 的优先，再按创建时间、ID 降序。 |

测验和问卷接口结果各自按未关闭优先、结束时间（缺失取开始时间）及 ID 降序排列，B 组活动补项在后。参与操作跳到网页。`ui/CourseModulesScreen.kt → WebPortalScreen` 通过 `loadUrl` 发起 GET，复用 WebView Cookie，启用第三方 Cookie、JavaScript 和 DOM 存储。下列 URL 没有原生 Body 或额外请求头，`#` 后为网页片段。页面内部状态码、答题表单与提交由网页处理，外部打开按钮仅用 `ACTION_VIEW` 传 URL。

| 网页入口 | 生成方法与用途 |
| --- | --- |
| W2 `GET /course/{courseId}/content#/` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L722) · `courseWebUrl` 或 `examWebUrl` 的 `classroom_exam` 分支。课程首页、课堂互动与随堂测试共用。 |
| W3 `GET /course/{courseId}/learning-activity/full-screen#/exam/{examId}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L712) · `examWebUrl` 普通测验，片段带测验 Long ID。 |
| W4 `GET /course/{courseId}/learning-activity/full-screen#/questionnaire/{questionnaireId}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L719) · `questionnaireWebUrl` 问卷，片段带问卷 Long ID。 |

<a id="forum"></a>

### 9. D 组 · 讨论区、主题、回复与点赞

入口为 `ui/CourseModulesScreen.kt` 的 `ForumCategoryScreen` 和 `TopicDetailScreen`。发帖和回复的 `content` 均是 `Fmt.textToHtmlParagraphs` 生成的 HTML 字符串。去首尾空白后逐行转义 `&`、`<`、`>`，每行包在 `<p>` 中，内部空行用 `<br>`，全空输入返回空串。

| 编号和请求 | 方法与请求参数 | 返回与边界 |
| --- | --- | --- |
| D1 `GET /api/courses/{courseId}/topic-categories` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L464) · `courseForumCategories` 读分类 | `topic_categories[]` 为空则取 `categories[]`。非对象根返回空列表。跳过非正 ID，映射 `ForumCategoryItem`。 |
| D2 `GET /api/forum/categories/{categoryId}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L487) · `forumCategoryTopics` 读分类帖子 | 优先 `result.topics[]`，无结果取根 `topics[]`。按置顶优先、创建时间及 ID 降序。非对象根返回空列表。 |
| D3 `GET /api/topics/{topicId}?fields={fields}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L501) · `topicDetail`，Query `fields` 为下列固定字符串 | 根对象解析为主题，非对象抛读取失败。非空 `replies[]` 直接使用，否则调用 D4。合并为 `ForumTopicDetail`。 |
| D4 `GET /api/topics/{topicId}/replies` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L501) · `topicDetail` 补读回复 | 依次取非空 `replies[]`、非空 `result.replies[]`，最后取 `list[]`。请求或对象解析失败按无回复处理。 |
| D5 `POST /api/topics` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L525) · `createTopic`。JSON `category_id: Long`、`title: String`（trim）、`content: String`、`uploads: []` | 返回根主题对象，非对象报发布失败。界面只在分类未关闭时提供发布入口，要求标题与正文非空白。成功重载 D2。 |
| D6 `POST /api/topics/{topicId}/replies` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L537) · `replyTopic`。JSON `content: String`、`uploads: []`，界面要求非空白 | 返回根回复对象，非对象报发表失败。成功清空输入并重载 D3。 |
| D7 `POST /api/topics/{topicId}/likes` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L547) · `toggleTopicLike`，本地 `currentlyLiked=false` 时发送 JSON `{}` | 通过 `apiJson` 后返回 true，不读业务字段。 |
| D8 `DELETE /api/topics/{topicId}/likes` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L547) · `toggleTopicLike`，本地 `currentlyLiked=true` 时无 Body | 通过 `apiJson` 后返回 false。两种操作均在页面先切换状态和计数，失败恢复原值。 |

D3 的 `fields` 原值为 `id,title,created_at,content,category_id,reply_count,like_count,current_user_liked,topped,uploads,created_by(id,name)`。

- `ForumCategoryItem` 取 `id,created_at`，`activity.id` 优先于 `activity_id`。标题和说明先取根 `title,description`，再取 `activity` 下同名字段。`is_closed` 在任一层为真即关闭。计数优先取正 `topics_count,replies_count,unread_topic_count`，各自回退 `topic_count,topics_and_replies_count,category_unread_topic_count`。
- `parseForumTopic` 与 `parseForumReply` 都读 `id,content,created_by.name,created_at,like_count,current_user_liked,uploads`，映射 `ForumTopicItem` 或 `ForumReplyItem`。主题还读 `category_id,title,reply_count,topped,is_topped`，两种置顶标记取或。列表和发帖场景中分类 ID 非正时用传入分类 ID，详情只依赖响应内的分类 ID。

<a id="bulletins"></a>

### 10. E 组 · 公告

| 编号和请求 | 方法 | 返回与边界 |
| --- | --- | --- |
| E1 `GET /api/courses/{courseId}/bulletins` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L294) · `courseBulletins` | 从 `bulletins[]` 取对象，跳过 `deleted=true`，课程 ID 和名称由调用方提供。按发布时间及 ID 降序，非对象根返回空列表。 |
| E2 `GET /api/courses/{courseId}/bulletins/{bulletinId}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L313) · `courseBulletinDetail`，任一 ID 非正不发请求 | 直接读根对象。请求异常、非对象或已删除返回 `null`。返回 ID 非正则沿用请求 ID。`ui/BulletinsScreen.kt → BulletinDetailScreen` 先显示传入公告，仅在得到新对象后替换。 |

两项均映射 `BulletinItem`，读 `id,title,content,created_at → publishedAt,updated_at → updatedAt,created_by.name → author,uploads`。标题缺失用“课程公告”，内容和作者缺失用空串，更新时间与创建时间相同时不保留。

**未接入的封装**。`latestBulletins()` 定义了 `GET /api/bulletins/latest`，无 Query 和 Body，走默认 `apiJson`。当前没有 UI 调用方。它同样读 `bulletins[]`、过滤删除项、按相同规则排序，从 `course.id` 取课程 ID，缺少课程对象时用 `course_id`，课程短名取 `course.display_name / course.name`。请求失败或非对象返回空列表。

<a id="rollcall"></a>

### 11. F 组 · 点名发现、记录与签到

#### 11.1 六项读取

`todayRollcalls` 把 `apiJson` 作为 `fetch` 传入 [data/RollcallFeed.kt](../app/src/main/java/top/nyqking/tronclasslite/data/RollcallFeed.kt)。今日列表 F1–F3 经 `parseRows` 要求 `rollcalls[]` 满足 `requireRows`，非空对象集合中还须有正点名 ID。课程详情中的 F3–F5 由 `courseRollcalls` 直接宽松读取 `rollcalls[]`，只收正 ID。两条链的错误策略不同。

| 编号和请求 | 方法、参数与时机 | 结果与边界 |
| --- | --- | --- |
| F1 `GET /api/radar/rollcalls?api_version=1.1.0` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/RollcallFeed.kt#L44) · `RollcallFeed.load` 每轮主请求。Query `api_version` 固定字符串 `1.1.0` | `RollcallProtocol.parseOngoingRadar`。覆盖多种点名方式。主通道完成后报告成功或错误，有可用结果即可展示。 |
| F2 `GET /api/timetable_rollcalls?course_ids[]={courseId}&rollcall_date={date}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/RollcallFeed.kt#L44) · `RollcallFeed.load` 仅在课程非空时请求。每门课重复一次 `course_ids[]`（Long），最后附 `rollcall_date`，`Fmt.shanghaiToday()` 生成上海时区 `yyyy-MM-dd` | `course_id` 非正取 `courseId`，课程名查本地映射，按历史规则解析。普通超时、404 等作为该来源失败。 |
| F3 `GET /api/course/{courseId}/student-onprogress-rollcalls` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/RollcallFeed.kt#L152) · `RollcallFeed.scanCourses` 逐课查进行中点名。`courseRollcalls` 也对当前课程发起 | `parseRollcall(…, defaultSessionStatus="in_progress", ongoing=true)`。前者保留未确认条目，后者请求失败可仅展示历史。 |
| F4 `GET /api/course/{courseId}/student/{uid}/rollcalls` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L771) · `courseRollcalls` 优先查个人记录，`store.userId` 非正时先尝试 `verifySession().id` | `parseRollcall` 历史规则。UID 仍无效跳过请求，或请求未得到对象时转 F5。成功空对象不触发回退。 |
| F5 `GET /api/courses/{courseId}/modules/rollcalls` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L771) · `courseRollcalls` 的备用历史路径 | 同 F4。获取失败按无历史。先按 ID 放入历史，F3 只有在该 ID 不存在或新项仍为进行中时才写入。 |
| F6 `GET /api/rollcall/{rollcallId}/lite` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L816) · `rollcallDetail`，雷达弹窗 `RollcallScreen.loadRadarDetail` 读取或重试 | 根对象映射 `RollcallDetail`。ID 和课程名取调用参数，正 `course_id` 优先，否则取 `course.id`，另读 `title,use_beacon`。非对象报错。过期关闭弹窗并退出，其他失败按列表三态处理。 |

[RollcallProtocol.kt](../app/src/main/java/top/nyqking/tronclasslite/data/RollcallProtocol.kt) 把 F1–F5 映射为 `RollcallItem`。正 `rollcall_id` 优先，否则取 `id`。共用 `title,rollcall_time / created_at → startAt,end_time → endAt,use_beacon → useBeacon,number_code → numberCode`，空白口令不保留。

- **主通道**。F1 取正 `course_id` 或 `courseId`，`course_title` 缩短后为空则查课程名。`status` 为 `on_call_fine,on_call,on_call_arrive_late,on_call_leave_early,on_call_arrive_late_leave_early,attended` 之一时保留并设 `studentStatus=on_call`，其余设 `status=in_progress`、`studentStatus=absent`。`sessionStatus` 固定 `in_progress`。
- **其他来源**。F2–F5 读 `rollcall_status,student_status,status,student_status_detail`。场次进行中、学生状态非 `on_call` 且原状态为空、`absent` 或 `in_progress` 时按进行中处理。否则依次用非空且非 `finished/in_progress` 的原状态、非空学生状态、非空原状态，最后 `unknown`。
- **类型**。F1、F3 依次判 `is_radar`、`is_number`、`type=self_registration`，其他归 QR。历史和课表先认 `source=manual`，再综合标志位和 `source/type` 文本依次判雷达、数字、自主，最后 QR。老师手动点名没有学生提交按钮。
- **统计**。`Fmt.attendanceBucket` 将迟到、早退及二者同时发生归入 `LATE`。`CourseDetailScreen` 在有非进行中记录且至少一项可分类为已到、迟到、请假或缺勤时，显示 `(ON_CALL 数 + LATE 数) × 100 / 非进行中总数` 的四舍五入百分比。未知的非进行中记录也在分母中。

#### 11.2 刷新顺序与旧数据

`TronClassLiteRoot` 在已登录且前台时每隔 4 秒尝试静默刷新，`ON_RESUME` 立即尝试，`ON_STOP` 使轮询停止。`AppState.loadRollcalls` 遇到在途任务，静默且不强扫时跳过，手动刷新会取消旧任务并另起一轮。`forceScan` 扫描传入的课程列表（通常是当前选中学期），默认最多 6 门并发。静默轮询只定向复查上轮 `courseScanOnly=true` 且仍进行中的点名所在课程。

`RollcallFeed.load` 按完成顺序收集，等待主请求有结论后才推送中间结果。`combine` 按 **F1 > F3 > F2** 合并同 ID，低优先级可补课程信息、标题、时间和口令。同轮 `use_beacon` 取 true 优先、其次 false、最后 null，全缺才沿用上轮值。进行中排前，再按开始时间、ID 降序。

主请求失败或其他来源未完成时可保留上轮未出现条目。逐课独有的进行中条目在复查未返回或失败时保留，复查确认消失后移除。所有来源都失败抛 `ApiException`，界面保留旧列表。过期和取消向上传播。首轮成功即使为空也只建立通知基线，此后按轮次和 ID 去重新出现的进行中点名。

#### 11.3 四种提交

以下均由 `putExpectResult` 发送 PUT，路径 ID 必传。JSON 都含 `deviceId: String`，取 `Store.deviceId`。除 F10 外无 Query。结果统一交 `RollcallProtocol.interpretAnswer`。

| 编号和请求 | API 方法与构造函数 | 除 `deviceId` 外的 JSON 字段 |
| --- | --- | --- |
| F7 `PUT /api/rollcall/{rollcallId}/answer_number_rollcall` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L829) · `answerNumberRollcall → numberBody` | `numberCode: String`，trim 后发送。UI 提示 4 位，实际只接受长度不超过 8 的输入变更、过滤为数字且非空白才启用提交。 |
| F8 `PUT /api/rollcall/{rollcallId}/answer_qr_rollcall` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L835) · `answerQrRollcall → qrBody` | `data: JsonElement` 条件发送。扫码数据缺字段时省略，显式 null、对象、数组、字符串或其他 primitive 保持 JSON 类型。 |
| F9 `PUT /api/rollcall/{rollcallId}/answer_self_registration_rollcall` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L841) · `answerSelfRollcall → selfBody` | 无额外字段。 |
| F10 `PUT /api/rollcall/{rollcallId}/answer?api_version=1.76` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L851) · `answerRadarRollcall → radarBody`，Query `api_version` 固定字符串 `1.76` | `latitude,longitude: Double`，`accuracy: Float`（非正取 8）。`altitude: Double?` 和 `altitudeAccuracy,heading,speed: Float?` 缺测量值仍写 JSON null。仅需要蓝牙时写 `radarSignal: String`。 |

**扫码输入**。[QrRollcallParser.parse](../app/src/main/java/top/nyqking/tronclasslite/data/QrRollcallParser.kt) 接受裸 JSON、路径为 `/j` 或 `/scanner-jumper` 的 HTTP(S) 链接及包含 `/j?p=` 的相对形式。只在本地解析，不访问扫码 URL。同名参数取首个，百分号解码保留字面 `+`。先尝试 `_p` 的 JSON 对象，再尝试紧凑 `p`。必须有正整数 `rollcallId`（可为数字字符串），`courseId` 不合法时为 0。指定场次扫码还会核对 ID，用户确认后才发 F8。

**雷达前置条件**。弹窗汇总打开以来观察到的 `use_beacon`，可识别布尔、非零/零数字及字符串 `true/false/1/0`。F6 成功优先用详情，再回退列表，再取 false。F6 普通失败只用列表，仍未知时允许手动选择。首次加载或重试期间均禁止提交。必须已定位且不忙，要求蓝牙时还须命中本场广播、用户 ID 有效、报文非空且有时间戳。`Location.toRadarFix` 取真实测量，`GeoCrypto.toGcj02` 将 WGS-84 转为 GCJ-02（超出代码定义范围则原样返回），`GeoCrypto.radarSignalOf` 根据广播、设备、用户与接收时间生成所需字符串。

**返回判定**。HTTP 2xx 且 `status` 未读到或等于 `on_call`、`on_call_fine`、`late` 才判 `AnswerOutcome.ok=true`，`late` 提示迟到。由于解析失败时对象为 null，2xx 非对象或无效 JSON 也可能被判成功，排查时需核对刷新后的记录。其他情况取 `error_code / errorCode` 及 `message`，由 `Fmt.explainRollcallError` 处理。

| 优先级 | 处理 |
| --- | --- |
| 已知错误码 | 如 `wrong_number_code`、`NUMBER_ROLLCALL_WRONG_NUMBER_CODE` 表示口令不正确，`QR_ROLLCALL_CODE_EXPIRED` 表示需要重扫，`ROLLCALL_RADAR_OUT_OF_SCOPE` 表示超出范围，`ROLLCALL_DEVICE_ALREADY_IN_USE` 表示设备占用。完整映射见 [Fmt.kt](../app/src/main/java/top/nyqking/tronclasslite/data/Fmt.kt)。 |
| 403 / 404 | 403 的“未开启此项服务”转为“老师未开启该签到方式”，否则用服务端消息或“没有权限”。404 提示点名不存在或已结束。 |
| 其他 | 采用非空白且小于 60 字符的消息，否则显示 HTTP 状态。401 或登录跳转已在读取层抛过期异常。 |

成功后 `RollcallActionSheet` 或 `ScanScreen` 提示结果、请求静默刷新并关闭。失败留给用户重试，不自动重发提交。

<a id="homework"></a>

### 12. G 组 · 作业记录、附件上传、草稿与撤回

`ui/ActivityDetailScreen.kt → ActivityDetailScreen.load` 先发 B3。若 `type=homework` 且未锁定，再调 `homeworkDetail`，该方法内部**再次请求 B3**，然后获取记录。调试时看到两次活动详情请求符合当前实现。

| 编号和请求 | 方法与发送条件 | 响应与边界 |
| --- | --- | --- |
| G1 `GET /api/activities/{activityId}/students/{uid}/submission_list` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L876) · `homeworkDetail`。优先用 `store.userId`，非正先调用 `verifySession`，仅正 UID 请求 | 根 `list[] → SubmissionItem`，无对象或数组用空列表。与活动一起组成 `HomeworkDetail`。校验或网络抛错交页面处理。 |
| G2 `POST /api/uploads` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L903) · `uploadFile` 登记。JSON `name: String` 文件名、`size: Long` 字节数且最小为 1、`parent_id: Int = 0`、`is_scorm: Boolean = false`、`is_wmpkg: Boolean = false` | 读根 `id,upload_url,storage_type,name,type,key`。非对象或无非空白上传地址时报错。存储类型转大写，缺失默认 `MEDIA`，`QINIU` 直接报暂不支持。 |
| G3 `PUT {upload_url}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L903) · `uploadFile` 将 G2 的地址字符串以 `http` 开头时直接使用，否则拼到 `baseUrl` 后。保留地址自带的 Query。两种编码见下表。 | 不跟随重定向，读超时 120 秒，要求 2xx。二进制 PUT 的 401/403 作为上传失败。成功后用登记 ID、登记名或原名、原始大小、登记类型及 key 构造 `UploadFile`，`allowDownload=true`。 |
| G4 `POST /api/course/activities/{activityId}/submissions` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L994) · `submitHomework`，无正草稿 ID。新草稿与直接正式提交共用 | 默认 JSON 规则，优先读响应对象 `message`，否则按 `is_draft` 返回“草稿已保存”或“作业提交成功”。 |
| G5 `PUT /api/course/activities/{activityId}/submissions` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L994) · `submitHomework`，正 `existingDraftId` 时更新或正式提交已有草稿，增加 `submission_id: Long` | 同 G4。成功后界面重载详情并 `refreshAll()`。 |
| G6 `PUT /api/submissions/{submissionId}/retract` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1021) · `retractSubmission`，JSON Content-Type，**请求体是零字节空串** | 读对象 `message`，缺失用“已撤回为草稿”。成功后重载详情。 |

G1 读取 `id,is_draft,comment,uploads,submitted_at / updated_at,final_score / score,instructor_comment,can_retract,is_redo`。分数和评语过滤空白，分数先按字段存在性回退，再滤空白。界面分开显示草稿与正式记录，继续编辑取第一条草稿，展示和带回草稿的附件均过滤 `source=auto-generated-pdf`。

#### G3 的文件编码

`HomeworkSubmitSheet` 通过 `OpenMultipleDocuments` 选择文件，`queryFileMeta` 查显示名、大小和 MIME，缺失分别用 `upload_file`、0、`application/octet-stream`。逐个执行 G2、G3，仅把成功项加入附件列表。移除列表项不调用服务器删除接口。

| `storage_type` | 请求体、Header 与失败信息 |
| --- | --- |
| `S3` | `Content-Type` 为文件 MIME，空白回退 `application/octet-stream`。Body 直接写原始字节，不带 Form 字段。失败提示 HTTP 状态。 |
| 其他受支持类型（含 `MEDIA`） | `Content-Type: multipart/form-data; boundary=…`。边界由 `----TronClassLite` 加去连字符的随机 UUID 构成。唯一必传表单项 `file` 为二进制，`filename` 中双引号换为下划线，分段 Content-Type 为文件 MIME。非 2xx 优先读错误对象的 `message`。 |

大小为正时固定请求长度，multipart 计入头尾。否则用 65536 字节分块模式，和 G2 登记时最小填 1 的逻辑分开。`copyWithProgress` 以 16 KiB 缓冲复制，总量已知时报告比例，完成时报告 1。流写完仍须检查 HTTP 响应。

#### G4 与 G5 的 JSON

| 字段 | 类型和内容 |
| --- | --- |
| `comment` | String。`Fmt.textToHtmlParagraphs(commentText)`，纯附件提交也带空串。 |
| `uploads` | Long 数组，含已经上传或从草稿保留的文件 ID。 |
| `slides`、`other_resources`、`uploads_in_rich_text` | 三个独立的空数组。 |
| `is_draft` | Boolean。true 存草稿，false 正式提交。 |
| `mode` | String，调用方传活动的 `mode`，方法默认 `normal`。 |
| `submission_id` | Long，仅 G5 发送。 |

`HomeworkDetail.canSubmitInApp` 要求非小组、普通模式、未关闭且未锁定，并且从未提交，或允许重交且（不限次数或尚未达到次数上限）。页面仅在取到 `HomeworkDetail` 后才能用这条完整规则检查重交。保存和正式提交均要求非忙、无上传在途、文字非空白或有附件，正式提交另需二次确认。`SubmissionCard` 仅给非草稿、`canRetract=true`、非重做、活动允许撤回且未关闭的记录提供 G6 入口，确认后执行。

<a id="files"></a>

### 13. H 组 · 原件、转码、预览和插图

`parseUploads` 从 `uploads[]` 跳过非对象、`deleted=true` 项，映射 `UploadFile`。读 `id,reference_id,name,size,type,allow_download,key,source`。`referenceId` 仅保留正值，名称默认“附件”，`allowDownload` 默认 true。`AttachmentRow` 当前没有按该字段隐藏下载按钮，下载能否成功还要看服务端响应。

| 编号和请求 | 方法与参数 | 响应及降级 |
| --- | --- | --- |
| H1 `GET /api/uploads/reference/document/{referenceId}/url?preview=true&refer_id={referId}&refer_type={referType}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1029) · `resolvePreviewSource` 在引用 ID 为正时请求。Query `preview` 固定 true，`refer_id` 为所属记录 Long ID，`refer_type` 为 UTF-8 URL 编码的字符串 | 默认 JSON，取根 `status,url`。请求或对象读取失败按无转换地址处理。 |
| H2 `GET /api/uploads/document/{fileId}/url?preview=true` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1029) · `resolvePreviewSource` 在无正引用 ID 时请求。仅发 `preview=true` | 同 H1，读取转换状态和地址。 |
| H3 `GET /api/uploads/reference/{referenceId}/blob` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1072) · `attachmentBlobUrl` 在引用 ID 为正时生成，供缓存、下载和缩略图使用 | 原始字节，跟随安全跳转。不同读取方法的错误规则见下表。 |
| H4 `GET /api/uploads/{fileId}/blob` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1072) · `attachmentBlobUrl` 在无正引用 ID 时生成 | 同 H3。 |
| H5 `GET {url}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1184) · `downloadToCacheFile` 使用 `resolvePreviewSource` 取到的地址。H1/H2 返回非空白 `url` 字符串时，以 `http` 开头直接使用，否则直接拼接站点。 | 当作 PDF 字节流。以 `file.referenceId == null` 决定是否跟跳转。此步骤下载失败由弹窗展示失败和下载原件入口。 |
| H6 `GET {imageUrl}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/TronClassApi.kt#L1079) · `Fmt.parseRichBlocks` 解析 HTML 中 `img.src`，`fetchBitmap` 显示，`saveImageToDownloads` 保存。URL 自带参数保留 | 网络图片按字节读入，允许安全跳转。`data:image` 在本地 Base64 解码，不产生 GET。 |

**如何选择预览源**。`resolvePreviewSource` 对 `png,jpg,jpeg,webp,gif,bmp` 直接返回原件 `ImageUrl`。对 `txt,md,csv,json,xml,log,py,java,kt,c,cpp,h,js,ts,html,css,sql,yaml,yml` 直接返回原件 `TextUrl`。其他扩展名先问 H1/H2。若 `status=processing`，PDF 直接取原件，其他格式提示转码中。其余情况有地址就用 H5，没有地址则 PDF 回退原件并跟随跳转，其他格式为 `Unsupported`。没有自动轮询转码状态。

**引用上下文**。`AttachmentPreviewDialog` 最终传入的活动及作业附件为 `learning_activity` 与活动 ID，公告为 `bulletin` 与公告 ID，讨论为 `topic` 与主题 ID。回复行虽然给 `AttachmentRow` 传 `reply` 和回复 ID，但 `TopicDetailScreen` 打开共享预览弹窗时仍传 `topic` 和主题 ID。核对 H1 时以弹窗为准。

**图片地址**。`Fmt.parseRichBlocks` 还原 `&amp;`，绝对 HTTP(S) 地址保留，`//` 开头补 `https:`，其他相对路径按有无前导斜杠补站点。图片附件缩略图也走 `fetchBitmap`，地址取 H3/H4。以下方法都来自 `TronClassApi.kt`，要求 2xx，连接超时仍为 15 秒。

| 方法 | 读取超时与头 | 结果和失败行为 |
| --- | --- | --- |
| `downloadToCacheFile` | 120 秒，默认 Accept | 最终同源响应按 `SchoolSession.expired` 判过期，其余非 2xx 抛下载错误。流写入 `cacheDir/preview_{fileId}_{referenceId或0}.pdf`、`.img` 或 `.txt`。 |
| `downloadToDownloads` | 120 秒，默认 Accept | 跟随跳转，只有最终同源 401 特判过期，其他非 2xx 报下载失败。进度总量优先正 `Content-Length`，其次附件大小。 |
| `fetchBitmap` | 30 秒，`Accept: image/avif,image/webp,image/apng,image/*,*/*;q=0.8` | 非 2xx、无效图像尺寸或无法解码时可返回 null，连接异常仍可能抛出。按 2 的幂降采样，目标边长不超过 2048，进程 LRU 约 24 MiB，键含会话代次及 URL。 |
| `saveImageToDownloads` | 60 秒，`Accept: image/*,*/*;q=0.8` | 非 2xx 报图片下载失败。取响应 Content-Type 的 MIME 部分，缺失默认 `image/png`，写入下载目录并返回 Uri。 |

`ui/AttachmentPreviewDialog.kt` 用 `PdfRenderer` 分页渲染，`Mutex` 串行打开页面，最多缓存 18 页位图。文本按 UTF-8 读取后取前 120000 字符，此限制不约束下载大小。Android 10+ 写 `MediaStore.Downloads` 的 `Download/TronClassLite`，写入时设 `IS_PENDING`，成功后清除，异常删除插入项。旧版写公共下载目录并返回 `Uri.fromFile`。缓存外部打开通过 `FileProvider` 授予读取权限，授权范围见 [file_paths.xml](../app/src/main/res/xml/file_paths.xml)。

<a id="updates"></a>

### 14. U 组 · 应用更新

[AppUpdater.kt](../app/src/main/java/top/nyqking/tronclasslite/data/AppUpdater.kt) 独立使用 `HttpURLConnection`。两项均为 GET，无额外 Query、Form 或 Body，不注入学校 Cookie。`User-Agent: TronClassLite-Updater/2.0`、`Cache-Control: no-cache`，关闭缓存与自动跳转，连接超时 12 秒。只接受 **HTTP 200**，301、302、303、307、308 逐跳解析 `Location`，总共最多 6 次连接。[UpdatePolicy.https](../app/src/main/java/top/nyqking/tronclasslite/data/UpdatePolicy.kt) 对首地址、每一跳和 APK 地址检查 HTTPS、主机非空、无用户信息及端口上界。其余状态（包括 401/403）报更新请求失败。

| 编号和请求 | 地址与触发 | 返回和校验 |
| --- | --- | --- |
| U1 `GET {manifestUrl}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/AppUpdater.kt#L24) · `AppUpdater.check`，String。`Store.DEFAULT_UPDATE_URL` 为 `https://ywcx.nyqking.top/lite/latest.json`。设置中可替换为自托管清单或 GitHub Releases API 地址。`normalizeUrlKeepPath` 保留路径，空白用默认地址，裸主机补 HTTPS，显式不支持的协议留待拒绝。 | 读超时 12 秒，最大 512 KiB，UTF-8 JSON 对象。`UpdatePolicy.parse` 返回 `UpToDate` 或 `Available(AppUpdateInfo)`。校验或连接异常由 `check` 转 `Failed`，取消继续抛出。 |
| U2 `GET {downloadUrl}` | [源码](../app/src/main/java/top/nyqking/tronclasslite/data/AppUpdater.kt#L71) · `AppUpdater.downloadApk`，String，来自 U1，支持相对最终清单 URL 解析。用户点下载后发起。 | 读超时 120 秒，最大 128 MiB，校验 SHA-256。写 `cacheDir/updates` 下的独立临时 APK，清理超过 24 小时的旧文件，本次失败删除本次文件。 |

`readBounded` 检查声明长度和实际读取量，拒绝空文件、超限和已知长度不符。清单字段按以下顺序取首个非空白 primitive 的去空白字符串。

| 语义 | 输入与规则 |
| --- | --- |
| 版本 | `versionCode / version_code` 有值须为正 Int，优先与 `BuildConfig.VERSION_CODE` 比较。`versionName / version_name / version / tag_name / name` 去前导 v 或 V，最长 100 字符。无版本码时要求 1–4 段点分整数，逐段与当前版本名比较，缺段补零。非新版直接返回 `UpToDate`。 |
| 自托管新版 | `downloadUrl / download_url / apk_url / url` 和 `sha256`。需要可解析的 HTTPS 地址与 64 位十六进制摘要。 |
| 有 `assets` 字段的新版 | 只从 `assets[]` 中筛选 `browser_download_url` 以 `.apk` 结尾的对象。先取唯一精确同名 `TronClass-Lite-{versionName}.apk`，否则要求仅有一个 APK。使用该项 `browser_download_url` 与 `digest` 的 `sha256:` 后缀值，缺失或歧义报错。不把顶层 `url` 当 APK。 |
| 可选展示字段 | `changelog / release_notes / notes / body` 为说明，`publishedAt / published_at / date` 取前 10 个字符，`force` 与 `force_update` 各自转 Boolean 后取或，缺省 false。 |

`AppState.checkUpdate` 在启动校验阶段结束后静默执行，也可从设置发起。静默、非强制且版本名与 `ignored_update_ver` 相同时不弹窗。保存更新源会使旧结果失效并触发新检查。`UpdateModalSheet` 在 `installApk` 前可复用已下载文件。每次安装都复查长度和摘要，用 `verifyArchive → checkIdentity` 确认包名相同、当前签名集合非空且完全一致、APK 版本码严格递增，且与清单提供的正版本码及非空版本名一致。无安装授权时打开系统设置并返回 false，回来后再次点击安装。通过后用 `{applicationId}.fileprovider` 和 `ACTION_VIEW` 交给系统安装器。

<a id="flows"></a>

### 15. 从用户操作追到请求

下面的只读示例在已登录的应用内调用，参数使用现有 `AppState.api` 和从课程列表选中的 `Course`。示例只取一门课的章节和活动，避免为单一列表触发整套课程请求。返回值为 B1、B2 的解析结果。示例函数仅用于说明调用方式，未加入项目。

```kotlin
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.TronClassApi

suspend fun loadSelectedCourse(api: TronClassApi, selected: Course) =
    api.courseModulesAndActivities(selected.id, selected.name)
```

调用方应在所属页面的协程中等待结果，保留取消信号，并在当前会话和课程仍有效时更新状态。若要处理学期切换或首页刷新，直接复用 `AppState.switchSemester`、`refreshAll` 和 `HomeRefresh` 的代次检查。

| 操作 | 典型顺序与观察点 |
| --- | --- |
| 首次登录 | W1 → A1 校验 → A2 核对身份 → 激活 → A1 取学期再 A3 取课程。A4 与课程链并行。恢复已有绑定从校验开始。 |
| 今日签到 | 课程就绪 → F1 与可用的 F2、F3 并发 → 按点名 ID 合并 → 数字 F7、扫码 F8、自主 F9 或雷达 F6 后 F10 → 静默刷新。顶部智能扫码可直接本地解析、确认后发 F8。 |
| 选课与成绩 | 切学期 → A3 → 进入课程触发 `loadCourseHub` → B1 后 B2，另并发 B4、C 组、D1、E1、F3 与 F4/F5。点测试、问卷或课堂互动打开 W2–W4。 |
| 作业 | A4 或 B2 → B3 → 未锁定作业再次 B3 → G1 → 新附件逐个 G2、G3 → G4 或 G5 → 重载。允许撤回时 G6 → 重载。成绩和评语看 G1。 |
| 讨论与公告 | D1 → D2 → D3 → 必要时 D4。发帖 D5、回复 D6、点赞 D7/D8。公告 E1 → E2，详情失败可继续显示传入内容。 |
| 文件 | 取 `uploads[]` → 图片或文本走 H3/H4，其他先 H1/H2 → H5 或原件回退。下载按钮取 H3/H4，插图走 H6 或本地解码。 |
| 更新 | U1 → 本地比较 → 用户确认 → U2 → 摘要、包名、签名及版本校验 → 系统安装。学校登录失败与更新源错误分别处理。 |

<a id="release-api"></a>

### 附录 · 发布脚本的外部请求

以下请求仅由 [scripts/github_release.py](../scripts/github_release.py) 在受控发布流程通过 `gh` 执行，独立于 Android 运行时。下表沿用代码传给 `gh api` 的仓库前缀 `repos/NielaoGanBu/tronclass-lite`，上传项使用绝对地址。认证由工作流 `GH_TOKEN` 提供，`verify/sign` 为 contents 只读，`publish` 具备写权限。未列请求体的 GET 只读。脚本依赖 `gh` 成功退出及 `require` 断言，不自行解析 HTTP 错误体、跟踪跳转或循环重试。

| 方法及相对路径 | 调用位置与请求数据 | 检查结果 |
| --- | --- | --- |
| `GET /git/ref/heads/main` | `check_ref` | `object.sha` 必须等于本地检出的触发 SHA，还检查仓库、事件及分支。 |
| `GET /tags?per_page=100` | `check_competitors`，固定整数 100，`--paginate` | 提取各项 `name`，拒绝版本竞争或回退。 |
| `GET /releases?per_page=100` | 同上，固定整数 100，`--paginate` | 读取各项 `id,tag_name`，复查时排除本次创建的发布 ID。 |
| `GET /releases/latest` | `previous_release` 和 `publish` | 先取 `tag_name`，再用 `gh release download` 按上一标签、仓库和 `--pattern latest.json --output -` 取清单，验证 `versionName,versionCode`。发布后复查 Latest 身份和附件。 |
| `POST /git/refs` | `publish`，必传字符串 `ref=refs/tags/v{version}`、`sha` | 创建保留标签，失败停止。 |
| `GET /git/ref/tags/{tag}` | `check_tag`，`tag` 为带 v 的版本字符串 | `object.type` 须为 `commit` 且 `object.sha` 匹配。 |
| `POST /releases` | `publish`，字符串 `tag_name,target_commitish,name,body`，布尔 `draft=true,prerelease=false` | 要求返回正整数 `id` 并验证草稿初始状态和空附件列表。 |
| `POST https://uploads.github.com/repos/NielaoGanBu/tronclass-lite/releases/{release_id}/assets?name={filename}` | `publish`，路径为正整数 ID，Query 为附件名字符串，`Content-Type: application/octet-stream`，逐个传文件原始字节 | 按草稿 ID 上传三份文件，随后重新读取发布核对摘要。 |
| `GET /releases/{release_id}` | `publish`，路径为本次返回的正整数 ID | `check_release` 核对 `id,tag_name,target_commitish,draft,prerelease` 和 `assets[].name,state,digest`，要求状态 `uploaded`、数量及 SHA-256 一致。 |
| `PATCH /releases/{release_id}` | `publish`，路径同上，布尔 `draft=false`、字符串 `make_latest=true` | 公开后复查发布、标签、版本竞争与 Latest。异常停止，不自动删除或改写标签和草稿。 |

发布脚本离线用例在 [scripts/test_github_release.py](../scripts/test_github_release.py)，包体验证在 [scripts/verify_release.py](../scripts/verify_release.py)。脚本调用的 `gh release download` 内部 URL 由 CLI 决定，源码只指定标签和附件条件。
