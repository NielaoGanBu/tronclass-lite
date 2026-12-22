# 上理助手 v3.0.5 正常账号余量监测（只读版归档）

本页记录早期只读构建。后续版本增加独立的[逐班授权自动加选](AUTOMATIC_ADDITION.md)，原有及默认提醒任务始终只读。

**正式源集已实现按班只读查询和提醒，未启用真实自动选课。** 本次只使用合成数据验证业务逻辑，未登录本人账户，未向校方发起业务查询、轮询、加选或退课。尚不能确认线上页面与适配代码完全匹配。

## 正常账号

1. 已验证学校账号并成功同步过本人的教务课表后，在「校园 → 自主选课 → 选课清单」选择实际年级。进入「余量监测 → 打开只读查询」。若需要重新认证，请关闭只读页，使用独立的「官网选课」窗口本人处理。
2. 在校方页按类别点「查询」，需要后续页面时手动加载更多。展开要看的课程和本人已选列表。待页面显示后点「读取结果」。只显示本次查询读到的页和教学班，不把未查询的目录或已选当成空列表。
3. 核对课程、班号、任课教师、时间地点和上次余量。勾选目标教学班、学期、1 / 2 / 5 分钟间隔，点「核对任务」。允许通知后仍需明确点「授权并开始监测」。本机预排、收藏和手工录入不能作为查询凭据。
4. 首次后台查询等待一个间隔，之后按勾选顺序每个间隔检查一个班。满员时不发起选课。有余量时如存在可复核的已选请求，会再查一次已选，识别同课或同班。每班最多提醒一次，不自动换班。没有可用已选请求时只提醒余量，不能推断本人可以选课。
5. 通知和监测页均可暂停、停止。暂停不延长自定的 30 分钟授权期，手动继续保留原间隔。失效、限流、安全验证、数据不一致、权限撤销和超时均中止任务，不自动重试。返回官网核对资格和课程冲突并本人选课。

## 代码边界

- [第一轮通知](https://bksy.usst.edu.cn/2026/1215/c11451a377126/page.htm)和[学生操作指南](https://bksy.usst.edu.cn/_upload/article/files/21/a3/595f7248485f9dbeb4c609eaf3a5/a6b381ea-cc31-46f5-acf7-e81ca0976ec8.pdf)确认年级窗口、预选课程、课程页签、查询、展开和已选操作。监测只接受 2026–2027 学年第二学期第一轮，并按北京时间检查年级时段。23:00 至 06:00 暂不监测。网页的实际可选状态优先。
- 只读窗口复用教务 WebView 会话，通过 AndroidX WebKit 在指定教务源的选课文档开始时安装只读观察脚本。入口、Display、Choosed 按 HTML 处理。脚本只观察三个已知查询路径的 XMLHttpRequest，筛选课程和班级字段，不访问认证表单、请求头或 Cookie。窗口禁止任意站点、非查询业务路径和表单提交。原认证和手动选课窗口不安装此脚本。
- 依据交接的只读结构，PartDisplay 读取 `flag` 和 `tmpList`，不推断 flag 成功码。教学班按 `kch_id`、`jxb_id` 区分，`jxbrl`、`yxzrs` 有效时计算余量，显示 `sksj`、`jxdd`、`jsxx`。ChoosedDisplay 须为数组。学期、账号、年级、`iskxk` 和模块 `N253512` 分别核验。完整请求参数和响应不会写入本机文件或日志。任务只在进程内保留完成只读查询所需的条件。
- 后台复用 `CampusSession.selectionRead` 的教务互斥锁、账号代次、当前学校 Cookie、已同步账号绑定及在校学号核对。教务当前学期课表仅用于校验账号，不能替代下学期已选。只使用官网这次查询实际给出的 GET 或表单 POST 条件，原生端固定只读路径。缺少明确课程标识、模块、学年学期，携带认证或签名字段，参数重复或容量异常时，不允许启动该班监测。应用不编造分页、请求模板或提交字段。
- 官网若更换请求路径、改用非 XMLHttpRequest、改动课程或教学班的 JSON 外层、改变页面学期字段或需要额外资源，可能无法读取结果。当系统 WebView 不支持文档起始脚本、课表绑定缺失或学校会话失效时也不能监测。此时请直接使用官网。当前验证不包含真实账号，也未验证真实站点全部资源和分页。
- **加选阻塞点**包括校方对第三方自动提交的许可与限频、正式写入路径与参数、联动教学班及年级专业资格、完整选中列表与时间冲突数据、成功与拒绝回执、超时后如何确认确已选中。公开指南说明的是网页操作和可见按钮状态，不能据此合成写入请求。真实后台引擎没有加选接口，未知响应不回放。调试构建仍保留[离线模拟提交](SELECTION_WATCH.md)，与本人查询隔离。

## 后台及验证

非导出的 Android `dataSync` 前台服务使用常驻通知，不需要悬浮窗。切换年级、账号或退出会清除任务。进程被系统回收、重启、节电与厂商后台限制、前台服务配额都可能导致延迟、中断或无法收到通知。不跨进程自动恢复。无法保证名额在提醒到达时仍有效。

测试使用合成 JSON、进程内模拟教务传输、无网络的 Node 页面事件和 API 35 Robolectric 原生渲染。可从项目根目录执行以下 PowerShell 命令。首次构建需有 AndroidX WebKit 1.12.1 缓存。

```powershell
$wrapper = @('-classpath', 'gradle/wrapper/gradle-wrapper.jar', 'org.gradle.wrapper.GradleWrapperMain', '--offline', '--max-workers=4', '-PunsignedCampusBeta=true')
node scripts/test_selection_reader.cjs
java @wrapper -PcampusUiTests=true :schedule:testDebugUnitTest --tests '*Selection*' --tests '*WatchCampus*' --tests '*UsstPortalTest' :app:testDebugUnitTest --tests '*ScheduleCampusUiTest.selection*' --tests '*CampusNavigationTest*'
java @wrapper :app:assembleDebug :schedule:compileReleaseKotlin :schedule:processReleaseManifest :schedule:lintDebug
```

本地交接目录为 `build/handout/selection-account-305/`。安装包为调试签名，支持 arm64-v8a 与 x86_64。正常账号界面截图中的课程、教学班及账号均为本地合成数据。当前环境未连接设备，未做真机安装和实际后台存活验证。
