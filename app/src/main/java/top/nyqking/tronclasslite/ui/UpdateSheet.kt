package top.nyqking.tronclasslite.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.BuildConfig
import top.nyqking.tronclasslite.data.AppUpdateInfo
import top.nyqking.tronclasslite.data.AppUpdater
import top.nyqking.tronclasslite.data.Store
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateModalSheet(
    app: AppState,
    info: AppUpdateInfo,
    onDismiss: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var downloading by remember(info.versionName) { mutableStateOf(false) }
    var progress by remember(info.versionName) { mutableFloatStateOf(0f) }
    var downloadedApk by remember(info.versionName) { mutableStateOf<File?>(null) }
    var errMsg by remember(info.versionName) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = { if (!downloading && !info.force) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassBadge(
                    text = if (info.force) "重要更新" else "发现新版本",
                    fg = if (info.force) p.signal else p.primary,
                    bg = if (info.force) p.signalSoft else p.primarySoft,
                )
                GlassBadge(
                    text = "v${BuildConfig.VERSION_NAME} → v${info.versionName.ifBlank { "?" }}",
                    fg = p.ok,
                    bg = p.okSoft,
                )
                if (info.publishedAt.isNotBlank()) {
                    Text(
                        text = info.publishedAt,
                        style = MaterialTheme.typography.labelSmall,
                        color = p.ink3,
                    )
                }
            }

            Text(
                text = "畅课 Lite v${info.versionName}",
                style = MaterialTheme.typography.titleLarge,
                color = p.ink,
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = p.cardAlt,
                border = BorderStroke(0.75.dp, p.line),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp, max = 220.dp),
            ) {
                Text(
                    text = info.changelog.ifBlank { "包含体验优化与问题修复，建议更新体验。" },
                    style = MaterialTheme.typography.bodySmall,
                    color = p.ink2,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                )
            }

            if (downloading) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("正在下载安装包…", style = MaterialTheme.typography.bodySmall, color = p.primary)
                        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = p.primary)
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = p.primary,
                        trackColor = p.cardAlt,
                    )
                }
            }

            errMsg?.let { msg ->
                Surface(shape = RoundedCornerShape(12.dp), color = p.signalSoft) {
                    Text(
                        text = msg,
                        color = p.signal,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }

            Button(
                enabled = !downloading,
                onClick = {
                    errMsg = null
                    val readyFile = downloadedApk
                    if (readyFile != null && readyFile.exists()) {
                        val started = AppUpdater.installApk(context, readyFile)
                        if (!started) {
                            app.showNotice("请先开启「允许安装未知应用」权限后重试")
                        }
                        return@Button
                    }
                    downloading = true
                    progress = 0f
                    scope.launch {
                        runCatching {
                            AppUpdater.downloadApk(context, info) { progress = it }
                        }.onSuccess { file ->
                            downloadedApk = file
                            val started = AppUpdater.installApk(context, file)
                            if (!started) {
                                app.showNotice("请在系统设置中允许安装未知应用，返回后再点安装")
                            }
                        }.onFailure {
                            errMsg = it.message ?: "下载失败"
                        }
                        downloading = false
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = p.primary,
                    contentColor = p.onPrimary,
                ),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text(
                    text = when {
                        downloading -> "下载中 ${(progress * 100).toInt()}%"
                        downloadedApk != null -> "立即安装新版本"
                        else -> "立即下载并安装"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    enabled = !downloading && info.downloadUrl.isNotBlank(),
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl)))
                        }.onFailure {
                            app.showNotice("无法打开浏览器下载")
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.75.dp, p.lineStrong),
                    modifier = Modifier.weight(1f).height(44.dp),
                ) {
                    Text("浏览器下载", color = p.ink2)
                }
                if (!info.force) {
                    OutlinedButton(
                        enabled = !downloading,
                        onClick = {
                            app.store.ignoredUpdateVersion = info.versionName
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, p.lineStrong),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Text("跳过此版本", color = p.ink3)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
fun UpdateSourceDialog(
    currentUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val p = LocalLiteColors.current
    var input by remember(currentUrl) { mutableStateOf(currentUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = { Text("更新源清单地址", color = p.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "支持自托管 latest.json 或 GitHub Releases API（/releases/latest）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.ink2,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    placeholder = { Text(Store.DEFAULT_UPDATE_URL) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = { input = Store.DEFAULT_UPDATE_URL },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("恢复默认地址", color = p.accent)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(input) }) {
                Text("保存", color = p.primary, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = p.ink3)
            }
        },
    )
}
