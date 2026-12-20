package top.nyqking.kb.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import top.nyqking.kb.DormApproval
import top.nyqking.kb.DormEnrollment
import top.nyqking.kb.DormNetwork
import top.nyqking.kb.DormPairing
import top.nyqking.kb.DormProblem
import top.nyqking.kb.DormTunnel

@Composable
internal fun AutomaticPairing(
    network: DormNetwork.Automatic,
    paired: Boolean,
    fromFailure: Boolean,
    onBusy: (Boolean) -> Unit,
    onUse: () -> Unit,
    onForget: () -> Unit,
    foreground: Boolean = true,
    fingerprint: suspend () -> String = { DormEnrollment.fingerprint(network) },
    connect: (suspend (String) -> DormProblem?)? = null,
) {
    val c = LocalKbColors.current
    val context = LocalContext.current.applicationContext
    val scope = key(network) { rememberCoroutineScope() }
    var digest by remember(network) { mutableStateOf<String?>(null) }
    var code by remember(network) { mutableStateOf("") }
    var running by remember(network) { mutableStateOf(false) }
    var waiting by remember(network) { mutableStateOf(false) }
    var feedback by remember(network) { mutableStateOf<String?>(null) }
    var showCode by remember(network) { mutableStateOf(false) }
    var showFull by remember(network) { mutableStateOf(false) }
    var confirmForget by remember(network) { mutableStateOf(false) }
    var retry by remember(network) { mutableStateOf(false) }
    var task by remember(network) { mutableStateOf<Job?>(null) }
    val normalized = if (showCode) DormPairing.normalizeCode(code) else ""
    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle

    fun progress(busy: Boolean) {
        running = busy
        if (!busy) waiting = false
        onBusy(busy)
    }

    fun stop(message: String) {
        if (!running) return
        task?.cancel()
        feedback = message
        retry = true
        progress(false)
    }

    // 在 ON_PAUSE 同步取消，避免 Compose 在后台暂停重组时仍有下一次轮询。
    DisposableEffect(lifecycle, network) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                code = ""
                stop("应用已离开前台，自动检查已停止。")
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            task?.cancel()
        }
    }
    LaunchedEffect(foreground) {
        if (!foreground) {
            code = ""
            stop("应用已离开前台，自动检查已停止。")
        }
    }
    LaunchedEffect(paired, network) {
        if (paired) {
            try {
                digest = fingerprint()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback = privateNetworkMessage(DormProblem.DEVICE_KEY)
            }
        }
    }
    Text(
        when {
            waiting -> "等待管理员批准"
            paired && fromFailure -> "请重新核实设备授权"
            paired -> "已启用个人通道"
            fromFailure -> "校外直连失败，可申请个人通道"
            else -> "校外查询本人电费"
        },
        fontWeight = FontWeight.SemiBold, color = c.text, fontSize = 17.sp,
    )
    Text(
        if (waiting) "请与管理员核对下方指纹前 12 位。前台每 12 秒检查一次，约 2 分钟后停止。申请在服务端保留 15 分钟。"
        else "申请时仅用本机匿名公钥和签名登记设备指纹，无需填写学校资料。管理员核对后即可查询。校方密码与会话不会交给接入服务。",
        color = c.muted, fontSize = 13.sp, lineHeight = 20.sp,
    )
    Text("接入服务  ${network.endpoint.host}", color = c.muted, fontSize = 12.sp, lineHeight = 17.sp)
    digest?.let { value ->
        Column(
            Modifier.fillMaxWidth().background(c.surfaceSubtle, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("设备指纹 · 前 12 位", color = c.muted, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showFull = !showFull }) { Text(if (showFull) "收起" else "查看完整指纹") }
            }
            Text(value.take(12), fontFamily = FontFamily.Monospace, color = c.accent, fontWeight = FontWeight.Bold,
                fontSize = 23.sp, lineHeight = 28.sp)
            if (showFull) {
                Text(value, fontFamily = FontFamily.Monospace, color = c.text, fontSize = 12.sp, lineHeight = 17.sp)
                TextButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("公钥指纹", value))
                    feedback = if (clipboard != null) "已复制完整公钥指纹" else "无法复制公钥指纹"
                }) { Text("复制完整指纹") }
            }
        }
    }
    if (showCode && !waiting) {
        OutlinedTextField(
            value = code,
            onValueChange = {
                code = it.take(64)
                feedback = null
            },
            singleLine = true,
            enabled = !running,
            isError = code.isNotBlank() && normalized == null,
            label = { Text("一次性配对码（可选）") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (normalized == null) "请输入 20 位十六进制配对码，可含空格。"
            else "配对码 15 分钟内有效，仅使用一次。无配对码可返回免码申请。",
            color = if (normalized == null) c.mustInk else c.muted, fontSize = 12.sp, lineHeight = 18.sp,
        )
    }
    feedback?.let {
        Text(it, color = c.text, fontSize = 13.sp, lineHeight = 20.sp,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (running) {
        if (!waiting) Text("正在验证设备和学校连接…", color = c.accent, fontSize = 14.sp)
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { stop("已停止自动检查。管理员批准后可手动再试。") },
        ) { Text("取消等待") }
    } else {
        Button(
            enabled = foreground && normalized != null && (!showCode || normalized.isNotEmpty()),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val input = normalized ?: return@Button
                if (running) return@Button
                code = ""
                feedback = null
                confirmForget = false
                showCode = false
                progress(true)
                task = scope.launch {
                    try {
                        digest = fingerprint()
                        ensureActive()
                        val error = DormApproval.request(input, pending = { waiting = true }) { attemptCode ->
                            ensureActive()
                            if (connect != null) connect(attemptCode) else DormTunnel.probe(context, network, attemptCode)
                        }
                        ensureActive()
                        if (error == null) onUse() else {
                            retry = true
                            feedback = privateNetworkMessage(error)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        feedback = privateNetworkMessage(DormProblem.DEVICE_KEY)
                        retry = true
                    } finally {
                        if (coroutineContext[Job]?.isActive == true) progress(false)
                    }
                }
            },
        ) {
            Text(when {
                showCode -> "使用配对码连接"
                retry -> "重新检查授权"
                paired -> "验证连接"
                else -> "申请校外查询"
            })
        }
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                showCode = !showCode
                code = ""
                feedback = null
            },
        ) { Text(if (showCode) "返回免码申请" else "使用一次性配对码") }
    }
    if (digest == null && !running && !showCode) {
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                progress(true)
                task = scope.launch {
                    try {
                        digest = fingerprint()
                        feedback = "仅在本机生成，未发送申请。可先将完整公钥指纹交管理员核实。"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        feedback = privateNetworkMessage(DormProblem.DEVICE_KEY)
                    } finally {
                        if (coroutineContext[Job]?.isActive == true) progress(false)
                    }
                }
            },
        ) { Text("仅在手机生成公钥指纹") }
    }
    if (!running && (paired || digest != null)) {
        TextButton(
            onClick = {
                if (!confirmForget) {
                    confirmForget = true
                    feedback = "将删除本机设备密钥和证书。重新启用需要再次授权。"
                } else {
                    progress(true)
                    task = scope.launch {
                        try {
                            if (DormEnrollment.forget(context, network)) onForget()
                            else feedback = "删除失败，请稍后重试。"
                        } finally {
                            if (coroutineContext[Job]?.isActive == true) progress(false)
                        }
                    }
                }
            },
        ) { Text(if (confirmForget) "确认清除设备身份" else "清除本机设备身份", color = c.mustInk) }
    }
}
