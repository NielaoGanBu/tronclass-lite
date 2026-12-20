# 上理助手 v3.0.0-beta.6 · 应用内住理钱包

**2026-12-20 · Android · 版本码 305 · `top.nyqking.tronclasslite.beta`**

beta.6 基于 [`v3.0.0-beta.5`](https://github.com/NielaoGanBu/tronclass-lite/releases/tag/v3.0.0-beta.5)
（`4f74faff013afefc2cc504a68ebe13c41eab381b`）。本轮把 `whxinna-kmp` 的
**支付宝授权登录、住理余额查询、支付宝充值**接到「校园 → 宿舍生活」的住理卡片中。
这三项都在本应用内完成，不再需要先跳到住理应用再回来。

## 现在可以做什么

- **支付宝授权登录住理**：点「登录住理」或未连接时的「充值」，应用向住理账号平台请求
  `authInfo`，再在应用内拉起支付宝 `AuthTask`。拿到临时 `auth_code` 后由应用直接调用住理
  `oauth/login`，令牌只留在本机。
- **首次登录绑定手机号**：支付宝尚未关联住理账号时，卡片内直接显示绑定表单，可走短信验证码
  （可选填登录密码）或原住理账号密码，成功后自动重新完成 OAuth。之后沿用上游的住理项目列表，
  在应用内选择校区/项目；已有项目的账号会直接进入钱包。
- **实时查询余额**：连接后自动查询，也可点「刷新余额」。余额来自当前住理账号的
  `staff/wallet`，分别显示可用余额、补贴、代金券和冻结金额（后三项仅在服务端返回时显示），
  并标明查询时间。这里的数值是到账后的账户余额，不会用本机手记或充值前后的差值推算。
  实盘取数按上游 `effectiveBalanceFen` 的顺序：`staff/wallet` 的 `effectiveTotalFen` →
  `get_user_related_details.balance_fen` → `query_pay_method` 中余额渠道的 `balance_fen` →
  当前会话的 `user_info.balance_fen`。前一个来源为零或没有正数时继续查下一个；所有来源都明确为零
  才显示 0，若主查询失败且没有正数回退则显示“暂未取得余额”而不会伪装成 0。真实账号上
  `staff/wallet` 可能返回全零而关联账户接口有余额，因此不能只读一个接口。
- **应用内充值**：点「充值」读取住理当前可用的固定档位，显示金额、赠送金额和档位说明；
  也可直接输入自定义金额。核对金额后点「确认并前往支付宝」，由支付宝 `PayTask` 打开收银台。
  客户端只把支付宝返回当作“已提交”，随后按住理同一笔订单的 `out_trade_no` 查询；只有住理返回
  上游定义的已支付状态才会显示「充值已到账」，然后重新查询真实余额。
- **原有本机记录保留**：手记余额、截图识别、本机账单仍与实盘余额分开显示，不会自动改成真实余额。
  原来版本里用于接管充值的外部应用入口只作为未注入数据源时的兼容兜底；正式应用构造的
  `WhxinnaWalletAccess` 声明支持应用内充值，登录、绑定和充值都走原生界面。

## 数据与边界

- [WhxinnaWalletAccess](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WhxinnaWalletAccess.kt)
  是 `WalletAccess`/`PhoneBindingAccess` 的真实实现：只使用上游的账号平台
  `https://pm.whxinna.com` 和登录响应下发的项目服务器。学校 Cookie、学号和密码不会发往住理，
  住理令牌也不会加进学校请求。
- 住理登录与学校会话相互独立，但按当前学校账号做本地隔离。每个不透明的学校 profile 经 SHA-256
  派生出存储键；[WhxinnaSessionStore](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WhxinnaSessionStore.kt)
  用 AndroidKeyStore 内不可导出的 AES-256-GCM 密钥加密整份 `WhxinnaSession` 后才存进应用私有
  SharedPreferences。退出住理删除对应密文；退出学校、切换账号/学校时清空全部住理会话记录。
  原上游实现是明文存会话，这里没有沿用那部分。
- 所有余额、档位、下单、查单仍通过 [Wallet.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/Wallet.kt)
  的归属校验、金额整数分、限额和一次性订单边界。发放到界面的状态只有查询时间、余额、档位、
  结算阶段与通用错误类别；支付宝签名串留在 `Checkout` 内，不写状态、不落盘、不打印。账号切换或
  页面隐藏后，旧协程的迟到回复会被归属检查丢弃。
- 支付宝 SDK 使用 15.8.43。登录用 `AuthTask`；充值用 `PayTask.payV2`。SDK 的 `9000`、`6001`
  或未知客户端结果都不能直接加余额，均继续查询同一订单是否由住理记入。

## 充值状态机

1. 固定档位从 `/webapi/v1/recharge/list_recharge_quota` 读取，过滤自定义占位项和重复/无效价格；
   自定义金额只接受大于 0、最多两位小数，换算为整数分后交 `WalletController.payCustom`。
2. 用户二次确认后才调用 `/webapi/v1/recharge/createorder`，拿到 `order_content` 后打开支付宝 SDK。
   每次购买使用随机请求 ID，但上游创建接口并不能按该 ID 幂等查单，这一点见下方限制。
3. `Settlement.PAID` 只表示客户端已支付成功，仍等住理入账；只有同一 `Order`、同一
   `out_trade_no`、支付成功且非零到账金额与购买金额一致的 `Receipt(CREDITED, ledgerId)` 才会把
   `Settlement.CREDITED` 写入界面。`TRADE_CLOSED` 显示订单已关闭；其它状态继续待核实。
4. 前台自动查询最多 6 次、间隔 2 秒，离开前台停止；可以手动「再次核对订单」，每次仍只查原单，
   不会重新下单。入账后重新查询余额，回读失败时只提示「充值已到账，余额待刷新」。
5. **创建结果不明的处理**：只有服务端明确返回业务拒绝（`result=false`）才视为未建单，可以重试。
   HTTP 错误、签名/响应异常、超时、截断响应或已有部分订单结果但缺支付参数，都保留为未决购买，
   禁止再次创建/调起收银台。这条修正来自移植审计：不能把网关超时当成“没下单”再让用户付一次。

### 继承自上游的协议限制

- `whxinna-kmp@03050abd` 的充值创建接口没有客户端幂等键，也没有按请求 ID 找回未返回
  `out_trade_no` 的订单的接口。因此：
  - 应用进程被杀/强制停止后，内存中的未决订单不会自动恢复；上游没有可用的恢复标识。
  - 创建请求结果不明时，界面会持续标为待核实并禁止重复下单；可先退出住理或重启进程，但上游
    无法证明先前订单未创建，用户应在支付宝账单或住理应用中自行核对后再操作。
- 取消或未知的支付宝回调也保留原订单并查询；上游没有从本应用取消待支付充值单的接口。
- 固定档位不可用时不阻止自定义金额；服务端仍是价格、限额、项目和账号有效性的最终校验方。
- 本轮只接线登录、余额、充值及相关会话/项目选择。`WhxinnaApi.kt` 为保持协议原样一并带入了
  上游共享层的其它模型与方法，但设备、BLE、洗浴订单、代扣、云卡等没有接入本应用的 UI 或状态机。

## 代码位置

| 内容 | 位置 |
| --- | --- |
| 授权登录、住理项目绑定、真实 `WalletAccess` 实现 | [WhxinnaWalletAccess.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WhxinnaWalletAccess.kt) |
| 支付宝授权结果解析 | [AlipayAuthorizer.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/AlipayAuthorizer.kt) |
| 加密会话存储与学校退出清理 | [WhxinnaSessionStore.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WhxinnaSessionStore.kt)、[CampusSession.kt](../../../schedule/src/main/java/top/nyqking/kb/CampusSession.kt) |
| 上游协议（MIT） | [WhxinnaApi.kt](../../../wallet-sdk/src/main/kotlin/com/whxinna/kmp/network/WhxinnaApi.kt)、[WhxinnaModels.kt](../../../wallet-sdk/src/main/kotlin/com/whxinna/kmp/model/WhxinnaModels.kt)、[WhxinnaSigner.kt](../../../wallet-sdk/src/main/kotlin/com/whxinna/kmp/crypto/WhxinnaSigner.kt) |
| 联合宿主与 UI | [LiteApp.kt](../../../app/src/main/java/top/nyqking/tronclasslite/ui/LiteApp.kt)、[ZhuliConnection.kt](../../../schedule/src/walletSdk/java/top/nyqking/kb/ui/ZhuliConnection.kt)、[ZhuliPayment.kt](../../../schedule/src/walletSdk/java/top/nyqking/kb/ui/ZhuliPayment.kt) |
| 既有订单状态机与安全边界 | [Wallet.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/Wallet.kt)、[WalletController.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WalletController.kt)、[WalletAccess.kt](../../../wallet-sdk/src/main/java/top/nyqking/wallet/WalletAccess.kt) |
| 测试 | [WhxinnaWalletAccessTest.kt](../../../wallet-sdk/src/test/java/top/nyqking/wallet/WhxinnaWalletAccessTest.kt)、[WalletBeta6Test.kt](../../../wallet-sdk/src/test/java/top/nyqking/wallet/WalletBeta6Test.kt)、[ZhuliNativeCampusUiTest.kt](../../../schedule/src/walletCampusTest/java/top/nyqking/kb/ui/ZhuliNativeCampusUiTest.kt)、[ZhuliConnectedCampusUiTest.kt](../../../schedule/src/walletCampusTest/java/top/nyqking/kb/ui/ZhuliConnectedCampusUiTest.kt) |

## 构建与验证

beta.6 起 `:wallet-sdk` 和 `src/walletSdk` 界面默认编入，不再需要 `-PwalletSdk=true`；
旧的 `src/walletLocal` 空壳入口已移除。普通 Debug/Beta 构建都包含支付宝 SDK 与真实住理提供方。

```bash
./gradlew --no-daemon :wallet-sdk:testDebugUnitTest :app:testDebugUnitTest :schedule:testDebugUnitTest
./gradlew --no-daemon -PcampusUiTests=true :app:testDebugUnitTest :schedule:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug :schedule:lintDebug :wallet-sdk:lintDebug
./gradlew --no-daemon :app:assembleBeta
python -B scripts/verify_campus_apk.py --unsigned-beta
```

### 2026-12-20 本机验证结果

Windows、JDK 25、Gradle 9.8.0、Android SDK Platform 37/Build Tools 37.0.0，均未配置个人中转地址。

| 检查 | 结果 |
| --- | --- |
| 三模块常规 JVM 单测 | `app` 225、`schedule` 144、`wallet-sdk` 52，合计 **421 项，0 失败/错误/跳过**。其中钱包模块含上游签名测试、原状态机测试、提供方与网关安全用例，以及 6 个账户余额回退/错误保持用例 |
| 原生 Compose/集成回归 | `-PcampusUiTests=true` 选中 **84 项：82 通过、2 项按原有 Assumption 跳过**（`CampusIntegrationTest` 的两项要求 Android/POSIX rename 语义，Windows 主机不执行）。`ZhuliConnectedCampusUiTest` 9 项、`ZhuliNativeCampusUiTest` 5 项全部通过，覆盖实际原生充值分支、自定义金额、两种手机绑定、归属不符退出和结果不明禁重下 |
| Android Lint Debug | 三模块任务成功，无 error。`wallet-sdk` 6 条均为新增依赖可升级提示，`app` 2 条 GradleDependency，`schedule` 130 条既有基线告警；钱包新增 Kotlin 源没有新增 Lint 告警 |
| Beta APK（Gradle 原始产物） | 余额回退修复后 `:app:assembleBeta` 成功（含 R8）。`top.nyqking.tronclasslite.beta`，`versionCode=305`，`versionName=3.0.0-beta.6`，arm64-v8a，未签名，16 KiB 对齐，**23,992,628 字节**，SHA-256 `6412b302e6f3a247d56e198707950198056dc74c5d49c119fd475b1a86bded1c` |
| 已签名 Beta6 交付包（余额修复版） | `USST-Assistant-v3.0.0-beta.6-arm64.apk`，**24,000,676 字节**，SHA-256 `a1fd5043505b91cee4badcd8d990ee0459e6f62b87c465d0f66af9bc98dd4150`。签名后包内 610 个 ZIP 条目的名称与内容均与未签名原件一致。`apksigner verify` 通过：1 个 signer，CN=USST Assistant Beta，RSA-3072，v2 与 v3 签名启用，v1/v4 未启用；证书 SHA-256 `8f1ecb17ca4eca0fcaec1175f7a88fe3eaad839ca56e9ddc072c80f867327c89`，与本机 beta 签名库及 GitHub 已发布 `USST-Assistant-v3.0.0-beta.5-arm64.apk` 的签名证书完全一致。`zipalign -c -P 16 4` 通过；包名仍为 `top.nyqking.tronclasslite.beta`，versionCode 305，与上一版 beta6 同签名同版本，可用 `adb install -r` 覆盖或重新安装 |
| Debug APK | 余额回退修复后 `:app:assembleDebug` 与验包成功，含同一真实提供方与 SDK；arm64-v8a + x86_64，59,812,162 字节，SHA-256 `ca2f16846efe4de3b18deb8f1d65e9645a45cdcead4d281e7295b679aa13ec52` |
| 验包 | `verify_campus_apk.py --unsigned-beta` 与 Debug 检查均通过：包名/版本/单一启动入口/10 个 widget、16 KiB 对齐、支付宝 AuthTask/PayTask、WhxinnaApi/Signer/WhxinnaWalletAccess、真实中文界面文案与协议 URL 均在；测试服务标记、私钥、嵌入 APK 均未发现；MIT 文件与源资产逐字节一致 |

以下为真机/线上验证边界，不把离线测试当作真实资金结果：

- 未使用真实学校账号、真实住理账号、真实支付宝授权或真实扣款进行端到端测试。交付包只在本机签名，没有上传或发布到 GitHub Release；签名私钥与口令保留在本机、不进入仓库或本文档。
- 上游 URL、参数、响应字段、状态字符串和异常判断沿用 `03050abd` 的公开源码；实际商户是否接受
  这份客户端版本、账号风控、支付宝应用注册、限额和最终入账，只能由真实环境验证。
- 本地验包只检查结构、版本、权限、打包符号、测试标记排除和摘要，不证明线上支付一定会成功。

## 上游来源

协议与页面来源为 [KazemiyaMione/whxinna-kmp，提交 03050abd8d928cb3be6d5023ffdca440b49efacb](https://github.com/KazemiyaMione/whxinna-kmp/tree/03050abd8d928cb3be6d5023ffdca440b49efacb)，
MIT，Copyright (c) 2026 KazemiyaMione。许可和上游免责声明原样保留在
[MIT 原文](../../../wallet-sdk/src/main/assets/whxinna-kmp-LICENSE.txt)与
[上游免责声明](../../../wallet-sdk/src/main/assets/whxinna-kmp-DISCLAIMER.md)，关于页可查看。

相对上游共享层的改动仅有：将 `expect/actual` 平台时间落到本模块 JVM/Android 目标、为
`WhxinnaApi` 增加释放 Ktor 资源的 `close()`，以及在上层新增上述网关。模型、签名和请求实现保持原协议。
