package top.nyqking.tronclasslite.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.nyqking.tronclasslite.data.Fmt

@Composable
internal fun AccountDiagnostics(app: AppState) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = remember(app) { app.store.deviceId }
    if (app.user == null) return
    val cache = remember(app.user) { app.store.attachmentCache() }
    var bytes by remember(cache) { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(cache) { bytes = withContext(Dispatchers.IO) { cache.bytes() } }

    Surface(shape = RoundedCornerShape(14.dp), color = p.cardAlt) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("设备标识（仅显示末四位）", color = p.ink, style = MaterialTheme.typography.titleSmall)
                    Text("•••• " + id.takeLast(4), color = p.ink2, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("deviceId", id).apply {
                            if (Build.VERSION.SDK_INT >= 33) description.extras = android.os.PersistableBundle().apply {
                                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        })
                    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "已复制设备标识", Toast.LENGTH_SHORT).show()
                }) { Text("复制完整标识") }
            }
            HorizontalDivider(color = p.line)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("课件缓存", color = p.ink, style = MaterialTheme.typography.titleSmall)
                    val size = bytes?.let { if (it == 0L) "0 B" else Fmt.fileSize(it) } ?: "计算中…"
                    Text("当前账号 $size · 总上限 150 MB", color = p.ink2, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(enabled = !clearing && (bytes ?: 0L) > 0L, onClick = {
                    clearing = true
                    scope.launch {
                        bytes = withContext(Dispatchers.IO) { cache.clear() }
                        clearing = false
                        val result = if (bytes == 0L) "课件缓存已清理" else "部分缓存未能清理"
                        Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (clearing) "清理中…" else "清理缓存") }
            }
        }
    }
}
