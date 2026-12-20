# 仅发布 GitHub Release 的手动签名流程

适用于 **v2.0.2 / 202 之后** 的版本。推送、打标签和 PR 都不会触发正式签名。普通 Android verification 不接触签名环境。

发布前设置 GitHub Actions 仓库变量 `USST_RELAY_DIGEST`。只填写管理员配置文件的 SHA-256 校验值（64 位小写十六进制），不上传配置文件本身。签名和发布阶段都会检查 APK 中的校验值，缺失时停止发布。

1. 用 PR 递增 `app/build.gradle.kts` 中的 `versionName`（如 `2.0.3`）与 `versionCode`，等评审、测试及合并完成。不要把密钥、快照或签名信息放进仓库。
2. 在 Actions → **Publish signed Lite APK** → **Run workflow** 选 `main`，填入 **不含 v** 的确切版本号和公开说明。不要输入密码。确认选择的提交可信且是预期发布版本。
3. 工作流使用触发时的固定 SHA。先无密钥跑单元测试、lint 和 debug 构建，再由独立的 `android-release` 环境签名。该环境只能允许 main，持有 `TRONCLASS_KEYSTORE_BASE64`（单行无换行）、`TRONCLASS_STORE_PASSWORD`、`TRONCLASS_KEY_ALIAS`、`TRONCLASS_KEY_PASSWORD`，不得把它们改成 PR 可见的仓库级变量或 Secrets。务必审阅合入 main 的工作流、构建脚本和依赖；只有受信任的代码可以接触这个环境。
4. 签名和发布两次使用 Build Tools 37.0.0 校验 APK、v2/v3 签名、v2.0.1 原始证书、arm64-v8a、包名及递增的版本。签名 job 只读仓库，临时签名目录在步骤结束时清理，只传递经过验证的 APK（Actions artifact 保留 1 天）。发布 job 不使用签名环境，按附件 ID 取包，复核摘要后才创建标签和 GitHub Release。
5. 先创建新标签，再创建独立的 Release 草稿并按草稿 ID 上传三份附件。三份摘要、标签指向、版本竞争与主分支均复核通过后，才把该草稿公开。工作流按仓库串行，但 GitHub 不支持跨多个 API 的原子发布：人工或其他程序仍可能并发变更。发布后若发现目标标签、附件摘要、版本或 Latest 不一致，工作流会报错，不会自动删改已有发布。
6. 成功后检查 **TronClass-Lite-版本号.apk**、**latest.json**、**SHA256SUMS** 三个附件。工作流会比对 GitHub 返回的三个 SHA-256。清单指向该 GitHub 版本的 HTTPS 下载地址，不写回主分支、仓库中的历史包、网站或自托管更新源。

若主分支已推进、版本已存在、前一版缺少有效的 `latest.json`，或存在更新的保留标签，流程会停止。若已创建标签后上传或核对失败，先检查该标签的目标提交、草稿与已上传附件；不要覆盖、强推或自动重用标签。确认实际状态后再决定人工恢复或发布更高版本。

离线测试（Python 3.11+，无签名权限、无网络）：

```bash
python3 -m unittest discover -s scripts -p 'test_github_release.py' -v
```
