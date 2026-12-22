package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.nyqking.kb.BuildConfig
import top.nyqking.kb.CampusSession
import top.nyqking.kb.DormNetwork
import top.nyqking.kb.DormProblem
import top.nyqking.kb.DormReadings
import top.nyqking.kb.DormResult
import top.nyqking.kb.DormSnapshot
import top.nyqking.kb.UsstPortal

internal data class DormPanel(
    val snapshot: DormSnapshot?,
    val message: String?,
    val action: String?,
    val busy: Boolean = false,
    val warning: Boolean = false,
    val cached: Boolean = false,
    val onAction: (() -> Unit)? = null,
)

/** 由宿主持有，分页预加载、切换与教务刷新均不发起宿舍请求。切换账号销毁在途任务与认证页。 */
@Composable
internal fun rememberDormPanel(
    student: String?,
    profile: String?,
    offline: Boolean,
    sync: CampusSession.Status,
    visible: Boolean,
    onVerifyStudent: () -> Unit,
    transport: UsstPortal.Transport? = null,
    network: DormNetwork = DormNetwork.Direct,
    onPairingRequested: (() -> Unit)? = null,
    retryAfterPairing: Boolean = false,
    consumeRetry: () -> Unit = {},
    foreground: Boolean = true,
    connectivity: Int = 0,
): DormPanel {
    val context = LocalContext.current.applicationContext
    if (student == "" && BuildConfig.DEBUG) {
        return DormPanel(
            DormSnapshot(DormReadings("36.50", "57.40", "12.00", "18.87"), 0L),
            message = "本机演示 · 仅显示示例读数", action = null,
        )
    }
    val access = remember(student, profile, offline, sync, network) {
        if (student != null && profile != null) CampusSession.dormAccess(context, profile, student) else null
    }
    if (profile == null || offline) {
        return DormPanel(
            snapshot = access?.last, cached = true, action = if (offline) "重新验证" else "学校登录",
            message = if (offline) "离线，联网并验证学校账号后可刷新。" else "登录学校账号后可查询本人的照明和空调余量。",
        )
    }
    if (student == null || access == null) {
        val busy = sync == CampusSession.Status.Syncing
        return DormPanel(
            snapshot = null, busy = busy, action = if (busy) "核验中" else "同步课表",
            message = "先同步课表核实本人学号，再查询照明和空调余量。",
            onAction = onVerifyStudent,
        )
    }
    return key(access.owner, network) {
        val scope = rememberCoroutineScope()
        val requestPairing by rememberUpdatedState(onPairingRequested)
        var last by remember { mutableStateOf(access.last) }
        var problem by remember { mutableStateOf<DormProblem?>(null) }
        var loading by remember { mutableStateOf(false) }
        var showLogin by remember { mutableStateOf(false) }
        var cached by remember { mutableStateOf(true) }
        var startedOn by remember { mutableStateOf(connectivity) }
        var prompted by remember(visible) { mutableStateOf(false) }
        val latestNetwork by rememberUpdatedState(connectivity)
        val canPrompt by rememberUpdatedState(visible && foreground)
        fun refresh(afterWebLogin: Boolean, callback: String? = null) {
            if (loading) return
            startedOn = latestNetwork
            loading = true
            problem = null
            cached = true
            scope.launch {
                try {
                    val result = CampusSession.refreshDorm(
                        context, profile, student, afterWebLogin, transport, network, callback,
                    )
                    when (result) {
                        is DormResult.Updated -> {
                            last = result.snapshot
                            cached = false
                        }
                        is DormResult.Failed -> {
                            problem = result.problem
                            if (canPrompt && !prompted && startedOn == latestNetwork &&
                                ((network == DormNetwork.Direct && result.problem == DormProblem.UNREACHABLE) ||
                                    (network is DormNetwork.Automatic && result.problem in approvalIssues))
                            ) {
                                prompted = true
                                requestPairing?.invoke()
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    problem = if (network is DormNetwork.Relay) DormProblem.RELAY_UNREACHABLE else DormProblem.UNREACHABLE
                } finally {
                    loading = false
                }
            }
        }
        LaunchedEffect(visible, foreground) {
            if (!visible) showLogin = false
            if (!visible || !foreground) {
                cached = true
            } else if (!loading && !showLogin && problem == DormProblem.SIGN_IN) {
                // Another school page may have renewed CAS while this card was away.
                // One read on return, never a login prompt or a timer.
                refresh(afterWebLogin = false)
            }
        }
        LaunchedEffect(visible, foreground, retryAfterPairing, connectivity, loading) {
            if (!visible || !foreground || loading || showLogin) return@LaunchedEffect
            val retry = retryAfterPairing && network is DormNetwork.Automatic
            val changed = startedOn != connectivity && problem in retryableNetworkIssues
            // Refresh stale data on entry only after the owner has enabled the private connection.
            val stale = network is DormNetwork.Automatic && cached && problem == null &&
                (last?.let { System.currentTimeMillis() - it.checkedAt >= 300_000L } ?: true)
            if (retry || changed || stale) {
                if (changed) kotlinx.coroutines.delay(500)
                if (loading || showLogin) return@LaunchedEffect
                if (retry) consumeRetry()
                refresh(afterWebLogin = false)
            }
        }
        HoldCampusNotices(showLogin && visible)
        if (showLogin && visible) SchoolSignIn(
            service = UsstPortal.Service.DORM,
            onDismiss = { showLogin = false },
            onAuthenticated = { showLogin = false; refresh(afterWebLogin = true) },
            onPrivateDormReturn = if (network is DormNetwork.Relay) { url ->
                showLogin = false
                refresh(afterWebLogin = true, callback = url)
            } else null,
        )
        val issue = problem
        val message = when (issue) {
            DormProblem.SIGN_IN -> "宿舍登录已失效，请在校方页面重新认证。"
            DormProblem.ACCOUNT_MISMATCH -> "宿舍与教务账号不一致，未显示本次读数。请核对校方登录账号。"
            DormProblem.NO_READINGS -> "宿舍系统暂未返回读数，请稍后再试。"
            DormProblem.INVALID_RESPONSE -> "宿舍系统返回的数据无法核实，请稍后重试。"
            DormProblem.UNREACHABLE -> if (network is DormNetwork.Relay) "无法连接校方认证站，请检查网络后重试。"
                else if (requestPairing != null) "学校直连失败。请接入校园网后重试，或点上方「校外查询」。"
                else "学校直连失败。请接入校园网后重试，或在电费网络中设置私有接入。"
            DormProblem.VERIFY_STUDENT -> "需要重新同步课表，核实本人学号。"
            DormProblem.DEVICE_CERTIFICATE, DormProblem.RELAY_UNREACHABLE, DormProblem.RELAY_TLS,
            DormProblem.RELAY_TRUST, DormProblem.RELAY_TIMEOUT, DormProblem.RELAY_NO_IDENTITY,
            DormProblem.SCHOOL_TLS, DormProblem.INVALID_NETWORK, DormProblem.DEVICE_KEY, DormProblem.PAIRING_REQUIRED,
            DormProblem.ENROLL_TLS, DormProblem.ENROLL_NETWORK, DormProblem.ENROLL_TIMEOUT, DormProblem.RATE_LIMITED, DormProblem.ENROLL_FAILED,
            DormProblem.PENDING_APPROVAL, DormProblem.APPROVAL_TIMEOUT -> privateNetworkMessage(issue)
            null -> when {
                last != null -> null
                network is DormNetwork.Relay -> "通过个人专用连接查询本人的照明与空调余量。"
                requestPairing != null -> "使用移动网络时，可点上方「校外查询」申请接入。"
                else -> "查询本人照明和空调余额。校外可在电费网络中设置私有接入。"
            }
        }
        val reopen = requestPairing != null && network is DormNetwork.Automatic && issue in approvalIssues
        val auth = issue == DormProblem.SIGN_IN || issue == DormProblem.ACCOUNT_MISMATCH
        DormPanel(
            snapshot = last.takeUnless { issue == DormProblem.ACCOUNT_MISMATCH || issue == DormProblem.VERIFY_STUDENT },
            message = message, cached = cached, busy = loading, warning = issue != null,
            action = when {
                loading -> "查询中"
                reopen -> "查看授权"
                auth -> "学校认证"
                issue == DormProblem.VERIFY_STUDENT -> "同步课表"
                issue != null -> "重试"
                last == null -> "查询余额"
                else -> "刷新电费"
            },
            onAction = {
                when {
                    reopen -> requestPairing?.invoke()
                    auth -> showLogin = true
                    issue == DormProblem.VERIFY_STUDENT -> onVerifyStudent()
                    else -> refresh(afterWebLogin = false)
                }
            },
        )
    }
}

private val approvalIssues = setOf(DormProblem.PENDING_APPROVAL, DormProblem.PAIRING_REQUIRED)
private val retryableNetworkIssues = setOf(DormProblem.UNREACHABLE, DormProblem.RELAY_UNREACHABLE, DormProblem.RELAY_TIMEOUT, DormProblem.ENROLL_NETWORK, DormProblem.ENROLL_TIMEOUT)

private val dormTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.CHINA)

@Composable
internal fun DormElectricityCard(panel: DormPanel, onSignIn: () -> Unit) {
    val colors = LocalKbColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.border, shape)
            .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuIcon(MenuGlyph.POWER, colors.accent, 21.dp)
            Spacer(Modifier.width(8.dp))
            Text("宿舍电费", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.weight(1f))
            if (panel.action != null) {
                Box(
                    Modifier.heightIn(min = 48.dp).clip(CircleShape)
                        .bouncyClick(enabled = !panel.busy, role = Role.Button, onClick = panel.onAction ?: onSignIn),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.background(colors.accentSoft, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (panel.busy) CircularProgressIndicator(Modifier.size(14.dp), color = colors.accent, strokeWidth = 2.dp)
                        else MenuIcon(MenuGlyph.REFRESH, colors.accent, 15.dp)
                        Text(panel.action, color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
        panel.snapshot?.let { result ->
            val values = result.values
            BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                val measurer = rememberTextMeasurer()
                val available = with(LocalDensity.current) { ((maxWidth - 25.dp) / 2).roundToPx() }
                val amountSize = if (maxWidth < 300.dp) 24 else 28
                // 按实际字宽决定能否并排。字体放大或读数很长时整列换行，避免截断数字或单位。
                fun fits(money: String?, power: String?): Boolean {
                    val amount = measurer.measure(
                        amountLabel(money),
                        style = TabNumStyle.copy(fontSize = amountSize.sp, fontWeight = FontWeight.Bold),
                    )
                    val remaining = measurer.measure(powerLabel(power), style = TabNumStyle.copy(fontSize = 13.sp))
                    return maxOf(amount.size.width, remaining.size.width) <= available
                }
                if (!fits(values.lightMoney, values.lightPower) || !fits(values.acMoney, values.acPower)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Meter("照明", values.lightMoney, values.lightPower, amountSize)
                        Meter("空调", values.acMoney, values.acPower, amountSize)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Meter("照明", values.lightMoney, values.lightPower, amountSize, Modifier.weight(1f))
                        Spacer(Modifier.padding(horizontal = 12.dp).height(58.dp).width(1.dp).background(colors.divider))
                        Meter("空调", values.acMoney, values.acPower, amountSize, Modifier.weight(1f))
                    }
                }
            }
            if (result.checkedAt > 0) {
                val date = Instant.ofEpochMilli(result.checkedAt).atZone(ZoneId.systemDefault()).format(dormTime)
                Text((if (panel.cached) "上次读数 · " else "更新于 ") + date, color = colors.muted,
                    fontSize = 12.sp, lineHeight = 16.sp, style = TabNumStyle)
            }
        }
        if (panel.message != null) {
            Text(
                panel.message,
                modifier = Modifier.padding(top = if (panel.snapshot != null && panel.warning) 6.dp else 0.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = if (panel.warning) colors.mustInk else colors.muted, fontSize = 13.sp, lineHeight = 19.sp,
            )
        }
    }
}

private fun amountLabel(money: String?) = buildAnnotatedString {
    if (money == null) {
        withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)) { append("暂无余额读数") }
    } else {
        append(money)
        withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)) { append(" 元") }
    }
}

private fun powerLabel(power: String?) = if (power != null) "剩余 $power 度" else "暂无电量读数"

@Composable
private fun Meter(name: String, money: String?, power: String?, amountSize: Int, modifier: Modifier = Modifier) {
    val colors = LocalKbColors.current
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.muted)
        Text(amountLabel(money), style = TabNumStyle, fontSize = amountSize.sp, lineHeight = (amountSize + 6).sp,
            fontWeight = FontWeight.Bold, color = if (money == null) colors.muted else colors.text)
        Text(powerLabel(power), color = if (power == null) colors.muted else colors.accent, style = TabNumStyle,
            fontSize = 13.sp, lineHeight = 18.sp)
    }
}
