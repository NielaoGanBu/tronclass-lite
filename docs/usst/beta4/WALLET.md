# 住理钱包接入与验收

> **历史文档。** 以下是 beta.4/beta.5 的“只交接官方应用 + 可选 SDK 空边界”设计记录。
> beta.6 已默认编入真实住理提供方，在应用内完成支付宝授权、余额查询和充值，见
> [应用内住理钱包说明](../beta6/README.md)。本文的 `-PwalletSdk=true`、钱包未连接及
> “未移植认证/签名”等描述不再代表当前版本。

**beta.4/beta.5 默认应用显示「钱包未连接」。** 当时工程没有配置住理授权服务或上理商户项目。校园页仍能保存本人核对的余额，在官方应用内登录、查余额、充值和核实到账。返回助手不会自动改余额。学校登录、校外电费、手记账单和住理钱包各自使用自己的数据来源。

[辛纳产品说明](https://www.whxinna.com/device/info/28)提及第三方应用对接，[住理用户协议](https://zhuli.whxinna.com/privacy-policy.html)第 2.8 和 7.5 条对未授权第三方工具有明确限制。未确认本应用有可用的上理项目授权。[支付宝 App 支付](https://opendocs.alipay.com/open/204/01dcc0)要求商户服务端提供支付参数。[支付成功判定](https://opendocs.alipay.com/support/01ray9)与住理钱包入账分开核实。

## 构建方式

| 构建条件 | 实际内容 |
| --- | --- |
| 默认（beta.4/beta.5 历史源码） | [本地入口（beta.5 快照）](https://github.com/NielaoGanBu/tronclass-lite/blob/v3.0.0-beta.5/schedule/src/walletLocal/java/top/nyqking/kb/ui/ZhuliConnection.kt)与[原有卡片](../../../schedule/src/main/java/top/nyqking/kb/ui/ZhuliWalletCard.kt)。当时不包含支付宝 SDK、不展示住理认证和原生支付按钮；该空壳已在 beta.6 删除。 |
| `-PwalletSdk=true` | `:schedule` 编入[可选界面](../../../schedule/src/walletSdk/java/top/nyqking/kb/ui/)和 [wallet-sdk](../../../wallet-sdk/) 及支付宝 SDK 15.8.43。没有注入受信服务时，仍使用官方应用交接。 |
| 再加 `-PcampusUiTests=true` | 仅在主机单元测试源集编译[合成服务和收银台](../../../schedule/src/walletCampusTest/java/top/nyqking/kb/ui/ZhuliConnectedCampusUiTest.kt)，通过 Robolectric API 35 操作真实 Compose 卡片。任何 APK 都不会装入这些测试实现。 |

```bash
./gradlew -PwalletSdk=true :wallet-sdk:testDebugUnitTest :wallet-sdk:lintDebug
./gradlew -PwalletSdk=true -PcampusUiTests=true :schedule:testDebugUnitTest --tests '*Zhuli*' --tests '*DormLifeCampusUiTest'
./gradlew -PwalletSdk=true :app:assembleBeta
python -B scripts/verify_campus_apk.py --unsigned-beta --wallet-sdk
./gradlew :app:assembleBeta
python -B scripts/verify_campus_apk.py --unsigned-beta --no-wallet-sdk
```

两个构建共用 `app/build/outputs/apk/beta/app-beta-unsigned.apk`。验包时使用对应开关，或者省略开关自动识别。切换前如需对比，请单独保留前一个产物。测试截图在 `schedule/build/reports/campus/wallet-test-*.png`，全部为合成数据。

本次检查中，启用 15.8.43 版 SDK 后，合并清单增加 `android.permission.ACCESS_WIFI_STATE`、6 个支付宝 Activity 及支付宝应用可见性声明。普通包无需这些组件。在缺少上理项目服务时，默认包已满足官方应用交接需求。

### 本次验证记录

2026 年 12 月 20 日，本机离线构建 Beta4（303），使用 JDK 25.0.2、Gradle 9.8.0、Android SDK 37.0，目标 JVM 17。两版均未注入个人校外接入地址，已验证四栏、个人版配对和电费的合成回归。

| 检查 | 结果 |
| --- | --- |
| 常规单元测试 | app 225 项、schedule 144 项全部通过 |
| 启用 SDK 的专项回归 | 93 项通过，含 wallet-sdk 25 项、schedule 55 项、app 13 项。9 个界面测试注入合成服务 |
| 默认专项回归 | 59 项通过，含 schedule 46 项、app 13 项。未编入合成钱包服务 |
| 合计 | 三组按模块、测试类和用例名去重后 437 项通过，无失败或跳过 |
| Lint | 三个模块均无错误。schedule 123 条警告，未涉及住理钱包文件。构建保留可选 BlockHound 服务引用和工具链弃用提示 |
| 未签名包 | 两版均通过 16 KiB ZIP 对齐、单一启动入口、10 个桌面组件、原有电费与 OCR 检查。可选版保留钱包控制器、支付宝入口和开源声明。两版均未检测到测试服务标记或上游私有客户端类 |

本次通用默认包 SHA-256 为 `75febefc5e58ba1e2b13cb151c62cbcc19b2f8cebc5e49003791d525064ac3aa`，可选 SDK 包为 `c18c197c104dc7f5fbd0c3dd17140808e8df1486a44df70953ad2b49c6f26a95`。重新构建或签名后须按新产物重新核对。

## 受信服务如何接入

1. 获得住理对该应用及上理项目的授权、登录与项目绑定契约、商户可售档位、订单与入账查询契约及获准的测试环境。学校登录不能替代住理认证。没有可核验的服务时，保持默认未连接状态。
2. 仅在开启 SDK 的宿主代码中，用 [ProvideZhuliWallet](../../../schedule/src/walletSdk/java/top/nyqking/kb/ui/ZhuliConnection.kt) 包裹现有校园内容，传入宿主创建的 [WalletAccess](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WalletAccess.kt)。它扩展已有 [WalletService](../../../wallet-sdk/src/main/java/top/nyqking/wallet/Wallet.kt)，不是网络协议。不得从 Intent、外部文件、任意 URL 或脚本动态选择服务。账号、手机验证和授权交互由获准的提供方完成，助手不接收登录表单、密码或验证码。
3. 每个学校账号使用独立的本地 profile。提供方通过 StateFlow 发布未登录、待手机验证、待选项目、已连接状态。每次重新授权创建新的 Connected 实例。仅提供服务确认过的项目及其归属，在退出、换号或权限撤销时作废关联。学校 profile 仅供本地隔离，不随请求外发。当前页面隐藏、演示模式、离线恢复和账号不符时均不进入在线流程。
4. 余额使用服务明确返回的整数分。零、缺失、赠送、冻结、总额分开处理。只读服务的 `rechargeOptions` 返回 null，充值仍交官方应用。可充值时先查未决订单，只允许服务返回的有效固定档位。创建必须按请求标识幂等，服务端必须校验用户、项目、钱包、商户、币种、价格和档位。服务须能在创建结果不明、切页、重启后恢复未决订单。助手不在磁盘保存支付参数。
5. [WalletController](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WalletController.kt)沿用 Wallet 完成一次下单和收银台交接。支付参数只由受信服务提供。取消、未知或成功的客户端返回都要核单。前台自动查询至多 6 次，间隔 2 秒，超时仍可手动查询。错单、错额或缺入账流水时不报到账。只有相同订单返回 CREDITED 并带有效入账流水才更新结果，随后重新查余额。入账已确认但余额回读失败时提示「余额待刷新」。不得根据本地记账或金额差额推算到账。

钱包查询、档位、建单及查单请求各有 15 秒超时。用户在收银台操作的时间不用于推断交易状态。服务实现应保证请求在主线程调用时不会阻塞界面，支持协程取消、服务端验签和幂等恢复。实际项目接入前还需验证测试商户范围、支付 SDK 的应用登记、回调和延迟入账行为。当前测试未使用真实登录、支付授权、订单或住理私有服务。

## 复用来源

上游为 [KazemiyaMione/whxinna-kmp，提交 03050abd](https://github.com/KazemiyaMione/whxinna-kmp/tree/03050abd8d928cb3be6d5023ffdca440b49efacb)。

| 上游源码 | 实际适配 |
| --- | --- |
| [LoginScreen 登录分支](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/androidApp/src/main/kotlin/com/whxinna/app/ui/screens/LoginScreen.kt#L214-L244)和[项目项](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/androidApp/src/main/kotlin/com/whxinna/app/ui/screens/LoginScreen.kt#L998-L1050) | 保留认证、验证手机和选择项目的分支与项目名称、地区、地址展示。替换成宿主主题与安全弹层，移除登录表单。 |
| [ProjectItem](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/shared/src/commonMain/kotlin/com/whxinna/kmp/model/WhxinnaModels.kt#L68-L79)、[WalletInfo](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/shared/src/commonMain/kotlin/com/whxinna/kmp/model/WhxinnaModels.kt#L318-L328)和[RechargeQuotaItem](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/shared/src/commonMain/kotlin/com/whxinna/kmp/model/WhxinnaModels.kt#L435-L442) | 提取展示字段，金额改用 Long 整数分，允许余额字段缺失。订单继续使用现有 Purchase、Order、Checkout、Receipt。 |
| [ProfileScreen 余额区](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/androidApp/src/main/kotlin/com/whxinna/app/ui/screens/ProfileScreen.kt#L859-L899)和[充值弹窗](https://github.com/KazemiyaMione/whxinna-kmp/blob/03050abd8d928cb3be6d5023ffdca440b49efacb/androidApp/src/main/kotlin/com/whxinna/app/ui/screens/ProfileScreen.kt#L1317-L1470) | [ZhuliPayment](../../../schedule/src/walletSdk/java/top/nyqking/kb/ui/ZhuliPayment.kt)沿用余额摘要、档位选择和赠额提示。取消预设金额兜底，按档位 ID 选择，支付前二次确认。 |

保留 [MIT 原文](../../../wallet-sdk/src/main/assets/whxinna-kmp-LICENSE.txt) 与 [免责声明](../../../wallet-sdk/src/main/assets/whxinna-kmp-DISCLAIMER.md)。上游声明仅限学习与技术研究，且没有厂商授权。SDK 版的「关于与开源许可」中可查阅来源。beta.4 阶段只做了边界和界面，没有移植上游协议；beta.6 的实际范围见[当前说明](../beta6/README.md)。
