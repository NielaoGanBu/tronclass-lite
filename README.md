# 上理助手 · USST Assistant

上海理工大学学生使用的非官方 Android 客户端，前身是畅课 Lite。打开「今天」就能看到下一节课在哪上、有没有正在进行的签到、最近一份作业什么时候截止。

**[下载 v3.1.2 正式版 APK](https://github.com/NielaoGanBu/usst-assistant/releases/download/v3.1.2/TronClass-Lite-3.1.2.apk)**　·　[最新发布与校验文件](https://github.com/NielaoGanBu/usst-assistant/releases/latest)　·　[反馈问题](https://github.com/NielaoGanBu/usst-assistant/issues)

Android 8.0 及以上 · ARM64 手机 · Kotlin / Jetpack Compose

| 今天 | 课表 | 学习 | 校园 |
| :---: | :---: | :---: | :---: |
| ![今天的课程、签到和作业提醒](docs/screenshots/today.png) | ![分时段周课表](docs/screenshots/week.png) | ![按截止时间排列的作业](docs/screenshots/home-tasks.png) | ![宿舍生活右上角的校外查询入口](docs/screenshots/release-campus.png) |

截图来自 Android 15 界面测试，使用示例数据。点击图片可查看大图。

## 第一次使用

1. 在发布页下载以 `.apk` 结尾的安装包。文件名沿用 `TronClass-Lite`，手机桌面显示「上理助手」。
2. 点「学校统一登录」，在校方页面完成认证。首次进入后同步课表，确认学期和课程与本人相符。学校可能要求二次验证。
3. 需要课堂签到时，在任意一级页点右上角「签到」。作业和课件都在「学习」页，左右切换「作业」和「课程」。

**从旧版升级**　畅课 Lite 正式版和上理助手 v3.0.0 可以直接覆盖安装。Beta 版与正式版包名不同，可并存，数据和设备授权不自动迁移。切换前请先备份个人课表、待办和笔记，确认恢复成功再卸载旧版。

## 校外怎么查宿舍电费

**v3.0.1 恢复了「校园 → 宿舍生活 → 校外查询」入口。** 即使还没有导入配置，也能打开它。v3.0.0 用户请先升级。

- **在校内**　先同步教务课表，再点「查询余额」。可分别查看照明和空调的剩余金额、电量及查询时间。不会代查其他宿舍。
- **在校外**　打开「校外查询」，导入管理员私下提供的 `.usst` 配置，点「申请校外查询」。向管理员核对设备指纹，保持申请页在前台，批准后应用会继续查询。等待超时可点「重新检查授权」。
- **换机或从 Beta 版切换**　新安装需要重新导入配置并申请设备授权。已在同一安装中启用过的设备会沿用有效配置，证书按需续签。

公开 APK 不附带私人中转地址和设备私钥。没有配置文件或授权时，请使用可直连宿舍系统的校园网。校外通道只服务于宿舍用电查询，住理钱包使用独立账号。离线时请留意「上次读数」的时间，缺失读数不按零处理。

## 底部导航

| 页面 | 常用操作 |
| --- | --- |
| 今天 | 查看下一节课、教室、签到、考试倒计时和近期作业。把常用信息放到桌面小组件。 |
| 课表 | 按周切换，手动加课、调课、标记停课、做笔记、设置课前提醒。已同步的课表可以离线查看。 |
| 扫码 | 点底栏中间的「扫码」识别签到码、洗浴设备码、网址或文本。双指缩放，轻点倍率可快速放大或还原。 |
| 学习 | 按截止时间找作业，浏览课件、测试、讨论、问卷、公告和点名记录。在「课程管理 → 卡片排序」调整六张卡片。 |
| 校园 | 查电费、使用住理钱包、看考试安排、查成绩与空教室、试算绩点、管理待办，或和同学对比空闲时间。 |

## 自主选课（v3.0.6 起）

- 打开「校园 → 自主选课」会自动读取本人在教务官网的已选课程，教务登录过期时先自动续登一次。读取失败会写明原因和诊断码，不会显示成空列表。
- 「校园 → 自主选课」提供按年级计算的第一轮开放时段、一次性提醒、手动教学班清单、收藏和预排课表。**预排不会提交选课。** 请在校方官网核对已选、余量及最终结果。[选课说明](docs/usst/3.0.2-beta.1/SELECTION.md)
- [v3.0.5 余量监测与自动加选](docs/usst/3.0.5-watch/AUTOMATIC_ADDITION.md)复用已有教务会话。默认只提醒，符合条件的通识综合素养普通单班可由本人逐班授权一次。**正常账号下点「确认授权并开始自动加选」后，满足条件时会向教务系统实际提交。** 本次开发只使用合成数据和本机回环，未联调真实账号或操作个人选课记录。

## v3.0.3 新功能

- 「设置 → 消息中心」可自愿订阅应用公告，系统提醒另行开启。匿名订阅在本机跨账号生效，前台自动更新，后台由系统安排补取，可能延迟。退订可清除本机公告。未登录时也可从「更多选项」进入。[通知服务说明](deploy/notices/README.md)
- 「设置 → 关于与开源许可」可访问作者 Kieran Nie 的[博客](https://blog.nyqking.top/)与[作品集](https://proj.knie.dev/)，也可直接[发邮件](mailto:nielaoganbu@163.com)或复制邮箱地址。

## 住理生活

在「校园 → 住理生活」选择支付宝授权或住理手机号密码登录。首次使用可能需要验证手机号、绑定学校项目。**住理密码和学校密码各自独立。**

- 登录后点「刷新余额」查看钱包读数。手记和截图识别结果保存在「更多」的本机记录中，并标注为非实时数据。
- 充值前核对学校项目和金额，再到支付宝确认收款方。支付后若显示待核实，请先查单和核对余额，避免重复付款。
- 点「扫码洗浴」对准浴室设备屏幕，也可手动输入编号或 MAC。登录住理后，通用「扫一扫」也可识别厂商七位屏幕码。扫码只查询设备，无需保存为常用设备。
- 核对项目、设备编号、位置、状态、单价、预扣和余额扣费方式后，点「确认开水」才会发起联网洗浴。无法确认远程能力、计价或余额渠道时，请按现场提示使用按键或官方住理生活。没有启用蓝牙控制或免密签约。
- 查询或开水失败时，页面会写明原因和住理的回复，并附一个可复制的诊断码。反馈问题时请带上它。
- **关闭页面不会停水。** 在用水页点「结束用水」，或从住理钱包点「查看并结束」。断网、超时或状态不明时，请核对现场水流和住理账单，避免重复开水。最终费用以已核实的结算账单为准。联网启停与计费尚未在真实浴室设备上验证。

## 隐私与反馈

学校登录由校方认证页处理，应用不读取也不保存学校密码。登录会一直保留到你退出：再次打开时先显示上次同步的内容，账号核实和更新在后台进行。畅课会话过期会自动经学校统一认证续登，学校要求重新输入密码时才会提示登录。上次的课程和作业加密保存在本机，退出登录即删除。启用校外查询时，设备单独申请访问证书，手机仍会验证校方 HTTPS 连接。住理登录和充值使用住理与支付宝服务。本项目不代表学校、畅课或住理生活。

反馈问题时请附应用版本、Android 版本、所在页面、网络类型和错误码。请遮盖学号、宿舍位置、登录票据、支付订单、二维码和设备指纹，不要上传私有配置文件或完整日志。

## 开发与验证

使用 JDK 17、Android SDK Platform 37.0 和 Build Tools 37.0.0。项目包含应用入口 `:app`、课表及校园服务 `:schedule`、住理钱包 `:wallet-sdk`。

```bash
git clone https://github.com/NielaoGanBu/usst-assistant.git
cd usst-assistant
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :schedule:testDebugUnitTest :wallet-sdk:testDebugUnitTest
./gradlew -PcampusUiTests=true :app:testDebugUnitTest --tests '*CampusUiTest' --tests '*CampusIntegrationTest' :schedule:testDebugUnitTest --tests '*CampusUiTest' --tests '*CampusIntegrationTest'
```

Windows PowerShell 可用 `java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain` 替换 `./gradlew`。Debug 版可从登录页右上角加载演示数据。自建版本如需校外配置导入，请先阅读[签发服务与授权管理](deploy/dorm-issuer/README.md)和[部署说明](deploy/usst-dorm/README.md)。

[开发与接口说明](docs/DEVELOPMENT_AND_API_GUIDE.md) · [正式签名与发布](docs/ANDROID_RELEASE.md) · [历次版本](https://github.com/NielaoGanBu/usst-assistant/releases)

## 来源与致谢

- 上理教务课表整合自 [NielaoGanBu/course-schedule](https://github.com/NielaoGanBu/course-schedule/tree/b96fd934a60543f14a85ebb52361a64848003a69) 的上理版。[MIT 许可](schedule/src/main/assets/course-schedule-LICENSE.txt)
- 住理模块参考并改编自 [KazemiyaMione/whxinna-kmp](https://github.com/KazemiyaMione/whxinna-kmp/tree/03050abd8d928cb3be6d5023ffdca440b49efacb)。[MIT 许可](wallet-sdk/src/main/assets/whxinna-kmp-LICENSE.txt) · [上游免责声明](wallet-sdk/src/main/assets/whxinna-kmp-DISCLAIMER.md)
