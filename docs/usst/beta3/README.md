# 上理助手 v3.0.0-beta.3

**2026 年 12 月 20 日 · Android · 版本码 302 · `top.nyqking.tronclasslite.beta`**

底栏由六栏变成 **今天、课表、学习、校园**。坐在教室里打开任意一级页，点右上方的「签到」就能处理点名。想查电费时，打开「校园」就能看到本人上次的照明和空调读数，点「刷新电费」可以重新查询。

[18 张原生界面预览](preview.html) · [验证明细](verification.json) · [旧版六栏截图](../campus-preview.png)

| 今天 | 课表 | 学习 | 校园 |
| --- | --- | --- | --- |
| [![今天，进行中的签到与最近截止](screens/today.png)](screens/today.png) | [![按周查看课程](screens/week.png)](screens/week.png) | [![学习，作业与课程并列](screens/home-tasks.png)](screens/home-tasks.png) | [![校园，照明和空调读数及查询时间](screens/campus-cached.png)](screens/campus-cached.png) |

以上是 API 35 Robolectric 原生渲染，使用合成账号、课表和读数。点图可看原始分辨率。预览页下载后可离线打开，保留同级 `screens/` 目录即可。

## 设计取舍与新旧入口

按上课前、课堂点名、赶交作业、查资料和宿舍生活几个典型场景评估。频率是场景判断，未采集用户使用记录。下表按已登录、从默认「今天」开始计数。一次点按或一次切页算一步，校方验证、实际提交、输入口令和系统授权另计。

| 原入口 | 使用频率与时效 | 新入口 | 原来 → 现在 |
| --- | --- | --- | --- |
| 今天 | 每次打开，优先看下一节 | 保留首页，日程、考试、个人待办和最近截止同屏呈现 | 0 → 0 |
| 课表 | 每天多次，需要快速翻周 | 独立「课表」，保留手动加课、临时调整、备忘与课程详情 | 1 → 1 |
| 签到 | 上课时限短，漏签代价高 | 四页顶栏固定「签到」，有点名时突出显示。今天还显示进行中的课程，通知直接打开签到页 | 1 → 1，通知直达 |
| 作业 | 每天检查，临近截止最紧急 | 今天点「畅课作业」或学习页「作业」。今天直接列出最近一项并可点开详情 | 列表 1 → 1，最近截止 1 → 0，最近详情 2 → 1 |
| 课程 | 查课件、公告和讨论，频率随课程变化 | 今天点「课程与课件」或学习页「课程」。可从对应教务课程进入匹配的教学班 | 1 → 1 |
| 工具 | 考试、查分、找教室等按需使用 | 「校园」直接展示考试、成绩与 GPA、空教室、个人待办、和同学对比、分享与壁纸、放假与调休 | 打开列表 1 → 1，具体工具 2 → 2 |
| 新增宿舍电费 | 偶尔查询，需要同时看金额和度数 | 「校园」首屏显示照明和空调，首次点「查询余额」，之后点「刷新电费」 | 上次读数 1，查询或刷新 2 |

选择四栏有三个原因。

1. 「今天」回答接下来做什么，「课表」支持跨天找时间和编辑，两者都值得保留。320dp 宽度下，同样的边距和内边距让每格宽度从约 47dp 增至 71dp。
2. 签到是需要立刻执行的动作。顶栏在四个一级页使用同一位置，点开后可从左边缘滑回、点返回或使用系统返回。编辑加课时如有点名也能直接进入，返回时保留草稿。
3. 作业和课程共用「学习」，顶栏直接切换，分别记住搜索和滚动位置，离开再回来保留原分段。从其他页打开未选中的分段最多需要两次点按。作为补偿，今天保留两个独立直达入口。「校园」完整展示原工具和生活服务，无额外目录层。小屏可纵向滚动。

[签到页](screens/home-rollcall.png) · [课程页](screens/home-courses.png) · [320dp 深色今天](screens/compact-today.png) · [小屏校园](screens/compact-dorm.png) · [大字课程](screens/compact-courses.png)

### 导航、离线与原功能

- [底栏映射](../../../app/src/main/java/top/nyqking/tronclasslite/ui/LiquidDock.kt) 将四个分页与具体功能区分开。[宿主](../../../app/src/main/java/top/nyqking/tronclasslite/ui/LiteApp.kt) 只使用一个横向分页器。点按、底栏拖动与全页滑动共用选中状态。学习分段不抢横滑手势。
- [入口路由](../../../app/src/main/java/top/nyqking/tronclasslite/MainActivity.kt) 继续识别 `OPEN_ROLLCALL`、`SHOW_TODAY`、`SHOW_WEEK` 及原有分享白名单。通知等待登录和更新弹层关闭，重复通知只保留一个签到页。课表组件和快捷磁贴进入已有主界面，分享支持未登录预览，确认后才保存。扫码结束回到发起它的页面。
- 保留数字口令、扫码、自主、定位及蓝牙点名，设置和签到页可管理防漏签。作业保留搜索、附件预览、草稿、提交和撤回。课程保留学期、列表与方块、置顶与隐藏、配色、卡片排序以及章节课件、测试、讨论、问卷、公告、点名记录。课表提醒、勿扰、日历、10 个小组件、备份与换机、外观、更新和许可证入口沿用原设置。
- 有缓存时可离线看课表、考试、成绩和个人待办。没有已核实会话时不展示畅课数据。离线点击签到后完成登录会接续原操作，取消后不会自动跳转。自定义畅课站点维持签到、作业、课程三栏，不开放上理教务和宿舍功能。

## 电费查询的范围

从「校园」的电费卡手动发起。手机直连校方 HTTPS 域名并使用系统证书校验。无后台轮询、房号输入、代查、充值或历史推算。校外网络可能无法访问，优先尝试校园网。学校门户可访问也无法保证宿舍系统可达。无需个人路由、服务器中转或 WebVPN。

| 字段 | 界面含义 |
| --- | --- |
| `SurplusZMMoney`、`SurplusZM` | 照明余额（元）、剩余电量（度） |
| `SurplusKTMoney`、`SurplusKT` | 空调余额（元）、剩余电量（度） |

- [会话与学号](../../../schedule/src/main/java/top/nyqking/kb/CampusSession.kt) 只允许已由上理教务响应核实的学号。旧版升级或恢复备份后若缺少有效绑定，先同步课表。畅课 ID 仅用于本地账号隔离，绝不替代教务学号。
- [传输](../../../schedule/src/main/java/top/nyqking/kb/UsstPortal.kt) 固定使用 `GET https://ssgl.usst.edu.cn/api/Voucher/GetDormElectricityFees`，无查询参数、请求体或用户输入。校方 Cookie 按每一跳的目标 URL 取得。会话失效后可经宿舍首页和学校认证站尝试恢复一次，需要交互时由用户点「学校认证」打开[校方 WebView](../../../schedule/src/main/java/top/nyqking/kb/ui/SchoolSignIn.kt)。不读取登录表单，不清空畅课或教务的 Cookie。
- [解析](../../../schedule/src/main/java/top/nyqking/kb/DormElectricity.kt) 要求 HTTP 200、JSON 类型、严格 JSON 文档、布尔 `Success=true`、数值 200 或字符串 `"200"`，以及 `Data.StudentId` 与教务学号完全一致。保留学号前导零。不允许重复的业务字段、HTML、尾随内容或字符串布尔。即使网络请求成功，`Status=999` 也按认证失效处理。
- [电费卡](../../../schedule/src/main/java/top/nyqking/kb/ui/DormElectricityCard.kt) 区分零、空和错误单位。部分缺失单独标出，四项都没有则不覆盖上次有效结果。网络异常显示上次查询时间和校园网提示。账号不一致时隐藏本次和已有读数。仅缓存四项数值与本地查询时间，使用账号与学号的联合摘要隔离，不持久化宿舍响应中的姓名、学号、住址、Cookie 或原文。读数不进入备份、分享、日志或小组件。
- 离线读取必须同时匹配本机加密账号绑定和教务学号。退出或切站清除读数，晚到的网络响应不能回写。宿舍查询独立于教务同步锁，失败仅影响电费卡。

[成功](screens/dorm-success.png) · [连接超时](screens/dorm-timeout.png) · [离线](screens/dorm-offline.png) · [错账号](screens/dorm-mismatch.png) · [零和缺失](screens/dorm-large-dark.png) · [尚未核实教务身份](screens/campus-before-verification.png)

## 两轮实现与验证

**第一轮** 完成四栏、独立签到、最近截止、校园工具和宿舍会话。匿名实测宿舍首页重定向到校方登录，接口返回 HTTP 200、`Success=true`、`Status=999` 且数据为空。初轮协议和校方跳转测试 18 项通过。原生渲染暴露 320dp 日期截断、电费卡过早堆叠，以及一次大字测试的 Compose 运行时异常。后者单项重跑通过，最终整套连续两次未复现。

**第二轮** 按实际文字测量电费卡，窄屏缩短日期，大字和长读数允许整列换行。补充跨账号缓存、退出时在途请求、可见认证回调、课程详情返回、离线登录取消和组件启动测试。冷启动测试复现了初始「今天」覆盖组件指定「课表」，已让指定目标优先并忽略分页器的首帧回写。同步与退出采用一致的锁顺序。保留工作区原有 beta.2 登录修复，包括限定的 8600 认证端口、误填 `/login` 纠正、回调延迟重试和卡片排序。

| 项目 | 最终结果 |
| --- | --- |
| 常规单测 | `:app` 225 项，`:schedule` 121 项，共 346 项通过，无失败或跳过 |
| API 35 Robolectric 4.16.1 | Windows 共 51 项，49 通过、2 跳过。隔离 Linux 无网络复跑同一批编译结果中的 `CampusIntegrationTest`，8 项全过，含 Windows 跳过的 AtomicFile 替换与 FileProvider 路径测试。去重共 51 项通过 |
| 课程过渡 | 列表 42 帧、方块 49 帧，688 ms 和 704 ms 的封面采样均为 RGB(221,233,255) |
| Debug Lint | 宿主无问题，教务库 0 错误、124 条警告，分类见验证明细。Beta 必要检查通过 |
| 离线发布策略 | 10 项测试通过，无上传、签名或发布 |
| 包体 | `:app:assembleBeta` 成功，最低 API 26、目标 36、仅 arm64-v8a、单一启动入口、10 个组件、两组自适应图标、文件授权隔离、内置校历及许可证、无测试 Activity 和演示课表，16 KiB 对齐检查通过 |

**未签名包** 位于 `app/build/outputs/apk/beta/app-beta-unsigned.apk`，共 19,857,168 字节。SHA-256 为 `e1f054aad51b40bd59fc5191bb1c417664e73795925fb03405fb98683402c87e`。签名后摘要会改变。未使用签名密钥，未提交、推送或发布。

**验证边界** 本轮仅对校方做无凭证 GET。登录成功、重复回调、错账号、无读数、网络超时与切换使用合成响应。未用真实凭证或进行签到、提交作业等写操作。ADB 无可用设备，未做安装、覆盖升级或真机扫码、定位、蓝牙与后台提醒验证。隔离 Linux 用于补跑文件系统相关的 Robolectric 测试。

### 复现

使用 Gradle Wrapper 9.8.0、SDK Platform 37.0 和 Build Tools 37.0.0。本次 Windows 使用 JDK 25，Linux 补测使用 JDK 17。渲染套件需单独启用，常规构建不要附带测试参数。

```bash
./gradlew -PcampusUiTests=true :app:testDebugUnitTest --tests '*CampusUiTest' --tests '*CampusIntegrationTest' :schedule:testDebugUnitTest --tests '*CampusUiTest' --tests '*CampusIntegrationTest'
./gradlew :app:testDebugUnitTest :schedule:testDebugUnitTest :app:lintDebug :schedule:lintDebug :app:assembleBeta
python3 -B scripts/verify_campus_apk.py --unsigned-beta
python3 -B -m unittest discover -s scripts -p 'test_github_release.py' -v
```

PowerShell 下可把 `./gradlew` 换成 `java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain`，把 `python3` 换成 `python`。原始界面图输出到各模块的 `build/reports/campus/`。常规与渲染测试共用 XML 目录，需要保留时在第二条命令前复制两模块的 `build/test-results/testDebugUnitTest/`。
