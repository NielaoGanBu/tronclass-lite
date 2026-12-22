package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.nyqking.kb.ShareCodec
import top.nyqking.kb.ui.LocalBathHandoff
import top.nyqking.wallet.BathReference
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.QrRollcallParser
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.SessionExpiredException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    app: AppState,
    target: ScanTarget,
    onDeviceCode: ((String) -> Unit)? = null,
    active: Boolean = true,
    onClose: () -> Unit,
) {
    ImmersiveBars()
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()
    val bathHandoff = LocalBathHandoff.current
    var pendingQr by remember { mutableStateOf<Pair<QrRollcallPayload, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun safeClose() = onClose()

    fun handleRawQr(raw: String) {
        if (target == ScanTarget.BathDevice) {
            if (ShareCodec.payloadFromText(raw) != null || QrRollcallParser.parse(raw) != null) {
                errorMsg = "这是签到或课表分享码，请对准水控设备二维码"
                return
            }
            if (onDeviceCode != null) onDeviceCode(BathReference.parse(raw)?.value.orEmpty()) else safeClose()
            return
        }
        if (target == ScanTarget.Smart) {
            ShareCodec.payloadFromText(raw)?.let { payload ->
                app.pendingScheduleShare = payload
                safeClose()
                return
            }
            BathReference.display(raw)?.let { ref ->
                val origin = app.backStack.dropLast(1)
                val canNavigate = origin == listOf(Route.Home) || origin == listOf(Route.Home, Route.RollcallPage)
                if (app.currentRoute == Route.ScanPage(ScanTarget.Smart) && canNavigate &&
                    app.user != null && bathHandoff?.offer(ref) == true) {
                    safeClose()
                    if (app.currentRoute == Route.RollcallPage) app.pop()
                    app.tab = LiteTab.Tools
                } else {
                    errorMsg = "这是住理水控码，请到校园页登录住理生活后扫码洗浴"
                }
                return
            }
        }
        val qr = QrRollcallParser.parse(raw)
        if (qr == null) {
            errorMsg = if (target == ScanTarget.Smart) "请扫描签到或课表分享二维码" else "未识别为畅课点名二维码"
            return
        }
        if (target is ScanTarget.RollcallQr && qr.rollcallId != target.rollcallId) {
            errorMsg = "该二维码属于其他点名（#${qr.rollcallId}）"
            return
        }
        val matchedCourse = app.rollcalls.firstOrNull { it.id == qr.rollcallId }?.courseName
            ?: (target as? ScanTarget.RollcallQr)?.courseName
            ?: app.courses.firstOrNull { it.id == qr.courseId }?.name
            ?: "点名 #${qr.rollcallId}"
        errorMsg = null
        pendingQr = qr to matchedCourse
    }

    val frames = remember { ScanFrames() }
    ScanViewfinder(
        frames = frames, active = active && pendingQr == null,
        title = when (target) {
            ScanTarget.BathDevice -> "扫码洗浴"
            ScanTarget.Smart -> "扫一扫"
            else -> "扫一扫点名二维码"
        },
        hint = when {
            target == ScanTarget.BathDevice -> "对准浴室水控设备二维码"
            target == ScanTarget.Smart && bathHandoff != null -> "对准签到、课表分享或住理水控二维码"
            target == ScanTarget.Smart -> "对准签到或课表分享二维码"
            else -> "对准教室大屏上的签到二维码"
        },
        manual = target == ScanTarget.BathDevice, error = errorMsg, onClose = ::safeClose,
    ) { raw ->
        if (target != ScanTarget.BathDevice && app.currentRoute != Route.ScanPage(target)) return@ScanViewfinder true
        errorMsg = null
        runCatching { handleRawQr(raw) }.onFailure { errorMsg = "二维码解析失败，请重新扫描" }
        errorMsg == null
    }

    val pending = pendingQr
    if (pending != null) {
        val (qr, courseName) = pending
        ModalBottomSheet(
            onDismissRequest = {
                if (!busy) pendingQr = null
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("确认扫码签到", style = MaterialTheme.typography.titleLarge, color = p.ink)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CourseGlyph(qr.courseId, courseName, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("课程：$courseName", style = MaterialTheme.typography.bodyLarge, color = p.ink2)
                }
                Button(
                    onClick = {
                        if (busy || !active) return@Button
                        busy = true
                        scope.launch {
                            val result = runCatching { app.signScanned(qr) }
                            if (result.exceptionOrNull() is SessionExpiredException) {
                                busy = false
                                pendingQr = null
                                safeClose()
                                app.handleExpired()
                                return@launch
                            }
                            val outcome = result.getOrElse {
                                if (it is kotlinx.coroutines.CancellationException) throw it
                                AnswerOutcome(false, "未能确认签到结果")
                            }
                            busy = false
                            if (outcome.ok) {
                                app.showNotice(outcome.message)
                                pendingQr = null
                                safeClose()
                            } else {
                                errorMsg = outcome.message
                                pendingQr = null
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.primary,
                        contentColor = p.onPrimary,
                    ),
                ) {
                    Text(if (busy) "正在提交…" else "确认并提交签到", fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                    onClick = {
                        pendingQr = null
                    },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("重新扫描", color = p.ink3)
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
