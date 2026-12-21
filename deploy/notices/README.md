# 上理助手通知服务

一个维护者使用的独立通知工作台。管理与公开读取分开部署，所有测试使用本地临时数据。不会自动迁移设备管理、学校登录或博客的账号与凭据。

## 日常使用

1. 接入被批准的 Tailscale 网络，访问管理 HTTPS 站点的 `/notice-admin/`，输入独立管理口令。不要使用学校密码。管理会话闲置 30 分钟失效，最长 8 小时。
2. 在「新建通知」中写标题、正文，可选填详情链接。标题最多 60 个字符，正文最多 1800 个字符，按纯文本显示。仅允许 `blog.nyqking.top`、`proj.knie.dev` 和 `bksy.usst.edu.cn` 的标准 HTTPS 链接。时间统一以北京时区输入，最长 30 天。点「保存草稿」后可在「通知记录」继续编辑，手机端通过「草稿与历史」切换。
3. 点「生成测试码」会先保存草稿，生成一个不进入公共列表的测试样稿。请只交给指定测试者。在测试手机「设置 → 消息中心」订阅应用通知，点「输入测试码」并填写 24 位码。测试码有效期最多 10 分钟，可能随草稿更早到期。在有效期内持码者均可读取，请勿在草稿写入私人数据或公开分享测试码。测试结果不代表正式发布，也不提供群发回执。
4. 正式发布前请先核对手机预览。点「预览并发布」，再次核对服务器保存的标题、正文、链接、到期时间和受众。勾选确认框并点「确认发布」。确认仅在本次会话、动作及该版本草稿上有效，两分钟后请重新预览。保存草稿和生成测试码都不会公开发布。
5. 误发时，在记录中选中生效中的通知，点「撤回通知」并二次确认。已发布内容不可原地改写，可复制为新草稿。到期与撤回的通知保留管理记录，在客户端下次成功同步时移除。用户可能已读或留存，撤回无法抹掉已看到的内容。
6. 网络中断时先刷新历史查看结果，再决定是否重试。刷新同一次发布或撤回请求不会产生第二条通知。每页 50 条，搜索和状态过滤针对当前页。同时生效的公开消息最多 50 条。使用完请退出登录。

## 客户端范围

- 默认关闭。订阅后应用才读取匿名公开列表，前台通过 SSE 接收版本变动并拉取完整快照，每 60–65 秒补取，后台使用 Android JobScheduler 定期联网补取。无厂商或 FCM 推送凭据，无强制保活。后台补取请求的周期为 15 分钟，系统省电、厂商冻结、断网、强行停止都可能延迟甚至阻止执行。恢复前台时再次同步。
- 系统提醒需单独启用。Android 13 及以上按需请求通知权限，关闭系统权限后仍可看应用内消息。首次或重新订阅只建立基线，历史条目不弹通知。离线期间积攒的有效新消息均标记为未读，只提醒最新一条。退订会清除本机缓存与系统任务，不影响签到、考试或上课提醒。
- 订阅是本设备的公共信息偏好，与学校账号无关。请求不含学号、账号、设备标识或学校 Cookie。仅测试请求在 Authorization 头发送临时码。服务没有设备注册表、阅读回执和用户画像。服务器与 CDN 仍会看到正常连接所需的网络信息，请对这三条路径关闭访问日志、请求头捕获及缓存，测试码不得出现在 URL 和日志中。

## 部署边界

| 服务 | 本机监听 | 入口 | 数据 |
| --- | --- | --- | --- |
| 管理端 | `127.0.0.1:18765`，waitress | 受限管理站点 `/notice-admin/` | 独立 SQLite 库、密码校验材料、发布快照 |
| 公开端 | `127.0.0.1:18766`，aiohttp | 作者博客 `/usst-notices/v1/` | 仅读取发布快照及短时测试样稿 |

运行时文件为 `admin.py`、`catalog.py`、`common.py`、`reader.py`、`requirements.txt`、`static/` 和 `ops/`。测试与工具文件无须上传。服务器使用 Python 3.11，两个服务共用仅由部署者可写的虚拟环境。管理端必须保持单进程，确保会话、限流、确认及快照导出的顺序一致。不要在公开服务中配置任何管理凭据。

### 首次安装

下列命令供获授权部署者在目标主机上执行。先将运行时文件放到 `/opt/usst-notices`。已有同名账号或服务时请核对用途后复用。示例不覆盖既有站点配置、不改变 SSH 转发策略。

```sh
cd /opt/usst-notices
python3 -m venv venv
venv/bin/python -m pip install -r requirements.txt
groupadd --system usst-notice-feed
useradd --system --no-create-home --shell /usr/sbin/nologin --gid usst-notice-feed usst-notice-admin
useradd --system --no-create-home --shell /usr/sbin/nologin --gid usst-notice-feed usst-notice-reader
install -d -m 0750 -o root -g usst-notice-feed /var/lib/usst-notices
install -d -m 0700 -o usst-notice-admin -g usst-notice-feed /var/lib/usst-notices/private
install -d -m 2750 -o usst-notice-admin -g usst-notice-feed /var/lib/usst-notices/public
install -d -m 0700 /etc/usst-notices
sudo -u usst-notice-admin /opt/usst-notices/venv/bin/python -B /opt/usst-notices/admin.py password
```

- `password` 交互式输入两次独立口令，14 至 256 字符。仅保存随机盐和 scrypt 校验值，口令不进命令行、仓库或环境变量。轮换时先停止管理服务，运行同一命令后再启动，以使旧会话失效。
- 在 `/etc/usst-notices/admin.env` 填写 `NOTICE_ADMIN_ORIGIN=https://实际管理域名`，不得含末尾斜杠或路径。默认端口已匹配两个配置片段，改端口时需同步反代。该文件设为 root 所有、0600。
- 在 `/etc/usst-notices/allowed-clients.conf` 中只添加实际批准的管理端来源 allow 规则，保留模板最后的 deny all。由部署者在私有环境中配置实际地址。不要信任任意转发地址头，不向公网暴露管理入口。当前方案只使用受限网络访问，不需 SSH 本地转发或新的 SSH 密钥。

```sh
install -m 0644 ops/usst-notice-admin.service ops/usst-notice-reader.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now usst-notice-admin.service usst-notice-reader.service
systemctl is-active usst-notice-admin.service usst-notice-reader.service
```

两个 systemd 单元分别运行，管理端写入私有数据库并原子替换公开快照。公开单元禁止访问私有目录和管理配置，不能写入快照。服务代码、虚拟环境及静态文件应由 root 管理，仅供服务用户读取。保留数据目录和从前的 revision，更新时请勿清空状态，否则已有客户端会拒绝倒退的版本。

### OpenResty 与 CDN

- 仅将 `ops/admin-location.conf` 包含到现有受限 HTTPS 站点。传入原 Host 与 Origin，保留 `/notice-admin/` 前缀，TLS 终止处仍需强制 Tailscale 访问控制。独立登录使用 Secure、HttpOnly、SameSite=Strict、限路径 Cookie。写请求需同源，除登录外，还需当前会话的 CSRF 头。
- 仅将 `ops/blog-location.conf` 包含到博客 HTTPS 站点。只开放 3 条完整 GET 路径，拒绝其他方法及查询串，不改博客首页或设备授权路由。关闭该前缀的 CDN 缓存、压缩、访问日志、响应缓冲与重写，SSE 读取超时建议 90 秒。授权头只用于测试入口，须原样转发。若源站看到的只有 CDN 共享出口，需在受信代理范围内正确恢复来源，避免大量用户共用限流桶。
- 反代配置须先按实际安装命令检查语法，再平滑重载。分别验证未获批准的客户端无法到达管理面、管理入口未登录不能读取历史、博客不能转发到写接口、SSE 首帧可及时到达。不要用公开群发做检查。
- 未部署时手机可正常使用其他本地功能。通知服务不可用时，消息中心提示更新失败并保留有效缓存。

### 只读协议

`GET /usst-notices/v1/feed` 返回版本为 1 的 JSON 对象。字段 `revision` 是递增整数，`serverTimeMs` 为服务器当前毫秒时间戳，`items` 为全部仍生效的公告。每项仅含 `id`、`title`、`body`、`url`、`publishedAtMs`、`expiresAtMs`。未查询到快照时返回 503，客户端保留已有缓存。

`GET /usst-notices/v1/events` 是 SSE 连接。建立连接后先发送当前版本号，发生变更时再次发送，空闲时 15 秒一次心跳。事件类型为 `feed`，数据为版本号，不包含消息正文或用户标识。

`GET /usst-notices/v1/test` 需要 `Authorization: Bearer {临时测试码}`，返回版本、服务器时间与单个 `item`。测试编号为负，与公开消息序列独立。无效或到期返回 404。过期测试文件在下一次生成或服务重启时清理，公开服务始终独立校验到期时间。

### 验证与回退

- 在仓库根目录创建 `build/notice-venv` 并安装 `deploy/notices/requirements.txt`，执行 `python -m unittest discover -s deploy/notices -v`。浏览器验证另需 Playwright 和 Chromium，执行 `python deploy/notices/check_ui.py --screens build/notice-preview`。从根目录使用 Gradle wrapper 执行 `-PunsignedCampusBeta=true -PnoticeInterop=true :app:testDebugUnitTest --tests '*NoticeLoopbackTest'` 验证 Android 客户端与真实 Python 读取服务的回环互通。这些测试只在临时目录和回环端口中操作。
- 先在隔离环境验证，再在部署环境用授权测试手机兑换短时样稿。没有真实发送授权时不要点「确认发布」。
- 回退时只移除这两条反代配置并停用这两个独立服务。保留 `private` 目录及 SQLite 备份，不按旧公开快照重置版本。可在停止管理进程后备份数据库，再重启管理端生成公开快照。切勿把数据库、授权文件、测试码或私有配置写入仓库。
