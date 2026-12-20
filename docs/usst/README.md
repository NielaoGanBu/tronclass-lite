# 上理助手 · 历史集成与验收记录

新版校外电费接入和住理生活见 [v3.0.0-beta.4 功能与验证](beta4/README.md)。四栏导航见 [beta.3 入口对照](beta3/README.md)。下文保留最初六栏方案的开发记录。

**2026-12-19 · Android 2.3.0（230）开发版**

学校认证完成后直接进入「今天」。原畅课底栏扩展为六页，点按、拖动底栏或在页面上左右滑动都能切换。首页不需要先选应用。登录页右上角可以恢复旧上理版备份或预览课表分享链接，Debug 另有本机演示。已有本机课表时，即使学校暂时不可达也能打开主界面。

[统一界面预览](campus-preview.png) · [小屏与深色](compact-dark.png) · [图标预览](icon-preview.png) · [10 个桌面组件](widgets.png) · [转场对比](cover-handoff.png) · [验证明细](verification.json)

![学校统一登录与六个分页的原生渲染结果](campus-preview.png)

## 第一轮　合并原生功能和品牌

基于宿主 `93063655` 的工作区，保留原有未提交的卡片排序、课程展示偏好和对应测试。将 [NielaoGanBu/course-schedule 的 main 版本](https://github.com/NielaoGanBu/course-schedule/tree/b96fd934a60543f14a85ebb52361a64848003a69) 中 Android 2.7.2 的上理版整合为 [`:schedule` 原生库](../../schedule/build.gradle.kts)。上游默认 `edition=usst`，仅采用上海理工大学数据流程。未引入多校测试版、上游签名材料、独立 APK 或其升级渠道。原应用继续负责签名、更新和包名。

- 教务数据包含当天安排、按周课表、考试、历年成绩、绩点试算和空教室。支持手动加课、临时改时间或地点、停课、备忘、个人待办、校历和调休。保留课前及重要课程强提醒、上课勿扰、日历同步、快捷磁贴、10 个小组件、同学空闲对比、二维码与链接分享、壁纸和本机备份。
- 课表资源统一使用 `kb_` 前缀。宿主附件与课表导出使用各自的 FileProvider，后者只开放 `cache/schedule/exports/`。日历关联按本机应用包名区分。日历、通知、勿扰、精确闹钟和后台运行能力均受对应系统授权约束。
- 采用钟楼、表盘、书页和星光组成的新标志。普通与圆形启动图标都带单色层，登录、启动、设置、通知、组件及新下载目录统一使用“上理助手”。历史发布文件名与包名仍按原升级协议保留。
- 在 [课程详情](../../app/src/main/java/top/nyqking/tronclasslite/ui/CoursesScreen.kt) 中为加载、失败、重试和数据到达保留同一个 `course_hero` 节点，预留进度环空间，刷新无需替换或重新定位头图。
- 上游 [MIT 许可证](../../schedule/src/main/assets/course-schedule-LICENSE.txt) 与原仓库文件逐字节一致，已装入 APK，在设置的「关于与开源许可」可见。

本轮通过两模块常规单测、Debug Lint 和 Debug 组装。后续逐帧检查发现，节点存在时共享图层仍可能闪空两帧，第二轮进一步修复。

## 第二轮　统一认证、导航与刷新

| 分页 | 可以直接完成的操作 |
| --- | --- |
| 今天 | 查看下一节课、当天安排、课堂点名、待交作业、临近考试和个人待办 |
| 课表 | 翻周、增改课程、临时调课。当前学期能唯一匹配课程且教师与课程代码无冲突时，可以进入畅课详情并返回原周 |
| 签到 | 查看点名、扫码、数字口令、自主签到、定位、蓝牙和防漏签监控 |
| 作业 | 查找截止时间、预览附件、管理草稿、提交或按学校规则撤回 |
| 课程 | 切换学期、列表和方块视图，查看课件、测试、讨论、问卷、公告、点名记录，调整卡片顺序与配色 |
| 工具 | 查询考试、成绩与 GPA、空教室，管理待办、同学对比、分享、壁纸、放假和调休 |

[主界面](../../app/src/main/java/top/nyqking/tronclasslite/ui/LiteApp.kt) 只维护一个 `HorizontalPager` 和一条悬浮底栏。[ScheduleHost](../../schedule/src/main/java/top/nyqking/kb/ui/ScheduleHost.kt) 提供页面和弹层，复用顶部栏、亮暗主题、设置及退出流程。页面缩放与透明度随滑动进度更新。通知、桌面组件、快捷磁贴及分享链接交给同一个 `MainActivity`，强提醒仍可按系统授权显示独立闹钟界面。

### 学校会话与数据边界

1. 默认站点 `1906.usst.edu.cn` 通过学校 WebView 登录。畅课验证后，[CampusSession](../../schedule/src/main/java/top/nyqking/kb/CampusSession.kt) 复用校方认证状态访问 `jwgl.usst.edu.cn/sso/jziotlogin`，自动同步课表、考试、成绩。空教室按所选时间查询。应用代码不读取登录表单或存储密码。
2. [UsstPortal](../../schedule/src/main/java/top/nyqking/kb/UsstPortal.kt) 按每个目标地址从 WebView 获取对应 Cookie，只处理已知的上理认证站点。学校返回的已知 HTTP 地址在访问前升级为 HTTPS。认证过期、验证码、脚本交互等情况可能仍需要在校方页面确认。
3. 实际匿名访问确认两个入口都会经 `ehall.usst.edu.cn` 到达 `ids6.usst.edu.cn/authserver/login`。验证在登录表单处停止。后续跳转、会话隔离、学号核对、教务接口解析和部分请求失败由[模拟学校响应测试](../../schedule/src/test/java/top/nyqking/kb/UsstPortalTest.kt)覆盖。真实账号的一次登录全链路仍待设备验证。
4. 只为默认上理站点启用教务同步。已绑定的畅课账号、已有课表的学号或多份教务响应发生冲突时阻止错误合并。会话切换会作废在途请求。网络异常保留可用的本机数据，未验证的畅课页面不显示账号内容。统一退出会清理本机教务与日程、停止监控和提醒，尝试移除已同步日历。
5. 公共校历和分享页面位于 `kb.nyqking.top`。分享内容放在 URL 片段中，打开应用后先预览，再由使用者决定是否保存。JSON 备份是可读的本地文件，可能包含学号、成绩、日程和同学课表，请妥善保管。备份不携带学校密码或浏览器 Cookie。

### 后台与转场

- 「今天」直接读取畅课已有点名和待交作业状态。课程、课表与待办共用前台时钟，应用退到后台暂停界面计时与前台轮询。桌面组件、提醒和常驻通知统一安排刷新。开启防漏签监控期间，按需把下一节课合到监控通知，结束后按用户偏好恢复常驻通知。旧监控结束回调不能覆盖新一轮状态。
- [共享封面裁切](../../app/src/main/java/top/nyqking/tronclasslite/ui/CourseCoverTransition.kt) 现在区分“尚未测量”和“离场页已卸载”。旧逻辑在首页先卸载、共享层稍后撤除时裁出空区域。修复后，最后几帧只取仍在屏幕上的页面可见区域与封面的交集。另修复了透明返回手势层拦截点按的问题。
- [原生渲染测试](../../app/src/campusTest/java/top/nyqking/tronclasslite/ui/CampusUiTest.kt) 固定示例课程、屏幕和动画时钟，检查语义节点、位置及像素 **(490, 300)**。旧版在测试时钟 **688 ms 和 704 ms** 显示底色 `RGB(242,244,247)`，修复后同帧为头图色 `RGB(221,233,255)`。列表 42 帧和方块 49 帧共 91 帧采样均通过，包含快速响应、失败重试与刷新场景。时间点属于测试时钟，实际设备的绘制节奏会有差异。

[方块修复前 CSV](grid-before.csv) · [方块修复后 CSV](grid-after.csv) · [列表修复后 CSV](list-after.csv)

![课程转场修复前后同帧对比](cover-handoff.png)

## 最终验收

| 项目 | 结果 |
| --- | --- |
| 常规单元测试 | `:app` 219 项、`:schedule` 110 项，共 329 项通过，无失败或跳过 |
| Android API 35 原生渲染与组件测试 | Robolectric 4.16.1 在 Windows 通过 30 项，跳过 2 项。隔离 Linux 环境用同一套编译结果复跑 `CampusIntegrationTest`，8 项全过，覆盖这两项。按用例去重共 32 项 |
| 平台差异 | Windows 跳过 Android AtomicFile 原位替换、AndroidX FileProvider URI 路径两项 POSIX 行为检查。Linux 均通过 |
| Debug Lint | 两模块 0 错误。宿主 0 警告，教务库 130 条警告，其中 86 条为 UseKtx、32 条为 UnusedAttribute，详见 [JSON](verification.json) |
| 离线发布策略 | 10 项测试通过，未使用正式签名、上传、发布或推送 |
| 包体核对 | APK v2 签名验证通过，单一桌面入口、10 个 AppWidgetProvider、独立文件授权地址、普通和圆形自适应图标及单色图层、校历和 MIT 许可均验证通过 |
| 源码一致性 | 干净构建的 API 35 测试完成后，以普通 Debug 配置重新打包。再次运行 Gradle 确认 `packageDebug`、`assembleDebug`、两模块常规单测均为 `UP-TO-DATE`。本次源码与 APK 指纹在 [JSON](verification.json) 中 |

本机 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，共 31,085,718 字节，最低 API 26，目标 API 36。Debug 使用 `top.nyqking.tronclasslite.debug`，支持 `arm64-v8a` 和 `x86_64`。已检查 Release 合并清单及打包任务配置，沿用 `top.nyqking.tronclasslite` 和 `arm64-v8a`。未构建正式包，Debug 可与正式包并存。

本次 APK 的 SHA-256 为 `c11e7d5f3032d831a60340a1db17668a5f42ceaf812a9c14b4df7c986747296e`。其他机器使用各自的 Debug 签名会产生不同摘要。源码指纹包含两个模块的 main 和 debug 文件、根与模块 Gradle 配置及 wrapper 属性，按相对路径和本地文件字节计算。

### 尚未在设备确认的部分

本机没有可用的 `Agent_API_35` 桌面。隔离模拟器进程启动失败，备用镜像的 SurfaceFlinger 无法初始化图形环境，ADB 没有可安装的设备。因此未完成安装、启动和真机冒烟。上面的界面图来自 API 35 Robolectric 原生绘制和示例数据。Debug 内置演示可查看离线教务流程，预览中的畅课数据由测试注入。

未使用真实学校账号。学校的二次验证要求、真实签到和作业提交、相机、蓝牙、定位、厂商后台策略、锁屏响铃、日历及实际桌面组件布局仍需在授权设备上确认。测试未调用真实提交接口。

本机自动审批拦截了整目录递归清理。已按文件核对并移除本次测试的大型镜像、下载包和临时运行时，`%TEMP%\usst-android-92bcd6d0` 下约 349 MB 的剩余工具文件和日志未纳入项目或 APK。

### 复现命令

使用 Android SDK Platform 37.0、Build Tools 37.0.0，设置 `ANDROID_HOME`。首次运行需要可用的 Gradle 依赖和 Robolectric 运行时。以下命令从仓库根目录运行。先跑渲染套件，最后用普通配置打包，确保测试专用 Activity 不进入交付 APK。

```bash
./gradlew -PcampusUiTests=true :app:testDebugUnitTest --tests '*CampusUiTest' --tests '*CampusIntegrationTest'
./gradlew :app:testDebugUnitTest :schedule:testDebugUnitTest :app:lintDebug :schedule:lintDebug :app:processReleaseMainManifest :app:assembleDebug
python3 -B scripts/verify_campus_apk.py
python3 -B -m unittest discover -s scripts -p 'test_github_release.py' -v
```

PowerShell 可将 `./gradlew` 替换为 `java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain`，将 `python3` 替换为 `python`。渲染原图及帧采样输出在 `app/build/reports/campus/`。两种测试模式会复用 Gradle 报告目录，需保留渲染套件 XML 时，请在执行第二条命令前保存 `app/build/test-results/testDebugUnitTest/`。
