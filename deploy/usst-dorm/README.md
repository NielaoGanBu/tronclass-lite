# 上理宿舍电费个人通道

仅限本人获准访问的学校宿舍服务。手机在校内可直接使用「学校直连」，在普通外网可选择专用设备认证通道。校园网络可达性由个人服务器负责。手机无须安装 Tailscale 或设系统代理。

## 网络结构

| 发起方 | 目的地 | 允许的内容 |
| --- | --- | --- |
| 手机 | 指定服务域名的 HTTPS 443 或 9444 | 经系统证书验证的 HTTPS 签发请求。只有挑战、公钥、签名及可选一次性配对码 |
| 手机 | 同一服务的 TCP 9443 | 设备证书认证的外层 TLS。第一段应用数据是发给宿舍站的 TLS ClientHello |
| 服务器 | `ssgl.usst.edu.cn:443` | 唯一固定 TCP 上游，内层 HTTPS 由手机和学校终止 |
| 手机 | `ids6.usst.edu.cn/authserver/` | 直连可见校方登录。浏览器导航回宿舍站时，由客户端拦截并在内层 HTTPS 完成一次校方回调 |
| 手机 | 宿舍 API | 仅 `GET /api/Voucher/GetDormElectricityFees`，不传学号、房间号或消息体 |

网络管理员应先确认学校允许该访问，且服务器本机可通过已获许可的路由解析并连接学校域名。只允许专用设备 CA 签发的本人设备证书。服务器能观察连入时间、客户端网络地址、流量大小和 TLS 元数据。学校登录表单、Cookie、票据和查询结果均不作为外层 HTTP 字段发送。

## 服务器侧

[stream.conf](stream.conf) 是已有 OpenResty/NGINX 的 `stream {}` 内部片段。模板默认只绑定回环地址。部署由服务维护者自行完成，仓库构建及测试不会修改远程环境。

1. 确认已启用 stream、stream SSL 和 stream limit conn 模块。使用平台信任的服务器域名完整证书链，以及单独的私有设备客户端 CA。服务器只需要客户端 CA 的公钥证书。访问密钥文件时按服务用户最小权限限制读取。
2. 将证书路径替换为受管路径，按批准的流量入口配置监听地址及端口。保持 `ssl_verify_client on`、固定校方域名、`proxy_ssl off` 和 `proxy_protocol off`。不要启用任意 CONNECT、HTTP 反代、请求体日志或 TLS 密钥日志。若已配置集中 TLS 终结，必须保留这一独立的原始 TCP 监听。
3. 如需撤销失窃设备，维护签发端的设备撤销名单，并在外层使用对应 CA 的 CRL（`ssl_crl`）或等效拒绝策略。仅停止续签不会立即撤销尚在有效期内的证书。不得允许未配对设备凭自己提交的身份信息换取授权。
4. 9444 是管理员单独维护的签发服务，下面提供客户端契约。该端口不转发学校请求。若使用前置 Web 服务，限定精确 POST 路径、请求大小和速率，禁用请求与响应内容日志，屏蔽不需要的头。签发 CA 私钥和授权记录只在受限签发进程内管理。
5. 使用维护者的 `nginx -t` 或 `openresty -t` 检查已填妥的配置。确认缺失或不受信客户端证书无法到达固定上游，再决定是否启用变更。服务域名由 CDN 托管时，客户端可以直接拨服务器公网 IPv4 并继续使用域名 SNI 和主机名校验。

## 构建和首次导入

从 v3.0.1 起，正式版和 Beta 都可使用 `USST_RELAY_DIGEST`。配置文件只包含小写域名、竖线和 IPv4，UTF-8 无 BOM、无换行，扩展名为 `.usst`。只把文件的 SHA-256 小写十六进制摘要交给构建流程。不要提交文件、密码、私钥或访问令牌。摘要校验导入的目标，不授予设备访问权。

```powershell
$env:USST_RELAY_DIGEST = (Get-FileHash -LiteralPath '私下提供的配置.usst').Hash.ToLowerInvariant()
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:assembleBeta
python -B scripts/verify_campus_apk.py --unsigned-beta
```

正式发布在仓库 Actions 变量中设置同名摘要。点击「校园 → 校外查询」导入配置并确认授权。测试版与正式版不能共享应用私有数据，需各自绑定。未设置摘要的本地构建仍可使用学校直连或手动配置。

## 设备授权与续期契约

- 免码申请和续期优先使用接入域名的 HTTPS 443（/usst-device/v1/challenge 和 /usst-device/v1/enroll），仅在挑战获取失败时回退到预置 IP 的 9444。配对码模式固定使用 9444，申请不跨端口重放。443 必须连接同一签发服务，关闭缓存、访问日志与重定向，并仅允许两个固定的 POST 路径。宿舍数据通道固定直拨 9443。所有端口均按服务域名发送 SNI 并校验主机名。内层始终使用 `ssgl.usst.edu.cn` 的名称、Host 与独立系统信任上下文。签发客户端无学校 Cookie、设备证书或 Authorization 头，禁跟随重定向。
- 每个账号和服务使用独立 AndroidKeyStore EC P-256 密钥。需要管理员预授权时，可点「仅在手机生成公钥指纹」，将界面显示的 SPKI DER SHA-256 小写十六进制指纹交给管理员核对。另一种方式是使用管理员提供的 20 位十六进制单次配对码，去空格并转换为小写，15 分钟内有效。服务端负责单次消费、限流、授权及撤销。
- `POST /v1/challenge` 发送 `{}`。成功为 HTTP 200 JSON，`challenge` 是 64 位小写十六进制的一次性随机字符串。两次 POST 均带 `Content-Type: application/json`，消息体不超过 4096 字节。
- `POST /v1/enroll` 发送 `challenge`、`publicKey`、`signature` 和可选 `code`。publicKey 为 SPKI DER 标准 Base64，signature 为对 UTF-8 字符串 `usst-dorm-v1:` 紧接原 challenge 使用 SHA256withECDSA 签出的 DER，再使用标准 Base64，无换行。管理员预授权和后续续签均省略 code。
- 首次点「申请校外查询」默认不传 `code`。无授权时签发端校验挑战和签名，仅登记设备公钥指纹，返回 HTTP 202 和 `{"pending":true}`。管理者在受信终端使用 `usst-dorm-admin pending`，与设备持有人独立核对指纹，确认后执行 `usst-dorm-admin accept <完整的64位小写指纹>`。手机默认展示前 12 位以便快速定位，可展开核对全部字符。申请在服务端有效 15 分钟。
- 只在前台当前账号等待时，每 12 秒重新申请一次独立挑战并签名，最多约 2 分钟。批准后继续签发及双层连接，验证通过后继续查询本人余额。取消、离开前台、退出或换账号都会终止等待，重新进入前台不会自动恢复。客户端停止等待不会删除服务器上已登记的短时申请，可点「重新检查授权」。
- 签发站必须同时核验挑战有效性、签名、授权或配对码。成功为 HTTP 200 JSON，`certificate` 是标准 Base64 DER 客户端叶证书。403 表示拒绝，429 表示限流，两者均终止本次等待。任何其他错误均不降级到无鉴权通道。
- 手机验证有效期、叶证书类型、可用扩展及公钥一致性，只向外层提供单张叶证书。有效期 24 小时，剩余不超过 2 小时时在下一次使用前续签。首次授权点击内完成签发及 9443 双层连接验证。配对码只在当次使用，不持久化。切回直连或退出清除接入配置及短期证书，设备私钥留在系统密钥库，可在自动配对页主动清除。卸载或清除应用数据后需要重新授权。

## 可重复的本地验证

1. 使用 `./gradlew :schedule:testDebugUnitTest --tests '*DormTunnelTest'`。生产网络代码连接仅绑定回环的合成签发、转发和宿舍服务，核对请求字段、签名、证书、公钥、有效期、两层 SNI、无鉴权拒绝与错误证书拒绝。
2. 安装本机 Python 的 `cryptography`，指定具备 stream SSL 和 HTTP SSL 的本机二进制文件，运行 `python -B deploy/usst-dorm/loopback_test.py --nginx <本机二进制路径>`。脚本在临时目录生成短期合成证书，把同一份模板的监听和唯一上游替换成随机回环端口，只启动一个临时进程，检查结束后停止并移除测试凭据。全程不访问学校、真实中转或个人文件。

3. 在仓库根目录运行下列命令，可额外让生产 Kotlin 代码与仓库里的 [签发服务](../dorm-issuer/README.md) 互操作。程序仅使用临时测试 CA、临时 SQLite 和合成设备身份。模拟管理员只批准与预期测试公钥相符的请求。客户端在首次 202 后等待 12 秒、重新挑战、取得证书并免码续签，随后在本机 NGINX 验证匿名 999、四项合成读数和错学号拒绝。第二台合成设备覆盖一次性配对码。真实 AndroidKeyStore 及设备网络仍需真机验证。

~~~bash
./gradlew -I deploy/usst-dorm/loopback.init.gradle :schedule:writeDormProbeClasspath
python3 -B deploy/usst-dorm/loopback_test.py --nginx /path/to/nginx --client-classpath schedule/build/reports/dorm-probe/classpath.txt
~~~

实现参考 [NGINX stream TLS](https://nginx.org/en/docs/stream/ngx_stream_ssl_module.html)、[NGINX stream TCP 上游](https://nginx.org/en/docs/stream/ngx_stream_proxy_module.html)、[Android Keystore](https://developer.android.com/privacy-and-security/keystore)、[Android KeyChain](https://developer.android.com/reference/android/security/KeyChain)、[OkHttp](https://square.github.io/okhttp/)。
