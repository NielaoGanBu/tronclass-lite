# 宿舍私有通道设备签发服务

供私人部署，签发端不验证学校身份。首次加入需管理者通过独立可信渠道核对设备公钥指纹或提供一次性码。学校登录和宿舍学号检查由 Android 客户端与学校完成。不要把配对码放入 APK、URL、日志或公开仓库。

## 运维

上海主机通过 systemd 单元 `usst-dorm-issuer` 运行 `/opt/usst-dorm-issuer/issuer.py`，使用 Debian 的 python3-cryptography。服务以独立低权限用户运行，仅使用 Unix 套接字。OpenResty 在 9444 上接收 HTTPS 签发请求，9443 上验证客户端证书并向固定宿舍系统转发 TCP。客户端在通道内再次验证校方 HTTPS。保留旧设备 CA 以兼容原手动证书。

在服务器的管理终端中运行以下命令。配对码仅交给受信设备持有人，任何拿到未使用码的人都可以登记自己的设备。

| 操作 | 命令 |
| --- | --- |
| 列出待审核公钥指纹与剩余秒数 | `usst-dorm-admin pending` |
| 核对手机展示的指纹后批准仍在等待的申请 | `usst-dorm-admin accept <64位小写公钥指纹>` |
| 创建一个 15 分钟有效的单次配对码 | `usst-dorm-admin invite` |
| 预先授权已当面核对的设备 | `usst-dorm-admin approve <64位小写公钥指纹>` |
| 列出授权指纹与登记时间戳 | `usst-dorm-admin list` |
| 停止某设备后续领证 | `usst-dorm-admin revoke <64位小写公钥指纹>` |
| 查看服务状态 | `systemctl status usst-dorm-issuer` |

撤销授权会阻止续签。已签发的证书仍可能使用至到期，最长 24 小时。紧急停止所有新连接时停用对应的 9443 stream 配置，验证 OpenResty 配置后平滑重载。仅停止签发服务不会中断已建立的连接。私有 CA 和授权库必须单独保护。旧版手动证书由独立 CA 管理。

## 协议

1. `POST /v1/challenge` 提交 JSON 空对象。服务端返回 120 秒有效的单次随机 challenge。
2. `POST /v1/enroll` 提交 challenge、publicKey（P-256 公钥 SPKI DER 的标准 Base64）、signature（对 UTF-8 文本 `usst-dorm-v1:` 拼接 challenge 的 SHA256withECDSA DER 签名，标准 Base64）和可选 code。请求为 application/json，最大 4096 字节。
3. 首次无配对码请求通过签名检查后返回 HTTP 202 和 `{"pending":true}`，只登记公钥指纹和过期时间，不签发证书。申请有效 15 分钟，最多同时保留 128 项。管理员应独立核对测试者设备的指纹，不要仅凭申请时间或队列顺序放行。每次重试均需新挑战和签名。
4. 200 返回 certificate（客户端叶证书 DER 的标准 Base64）。403 表示配对码或挑战失效，429 表示需要稍后重试。已授权密钥无需再传配对码。服务重启后请重新请求挑战。

公网验证覆盖未授权拒绝、单次码、重复挑战拒绝、跨设备重复用码拒绝、无配对码续签、新证书双层 TLS 访问学校、撤销后续签拒绝。匿名学校响应 HTTP 200、业务状态 999 只证明连通，不能视为查费成功。
