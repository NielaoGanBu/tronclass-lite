/*
 * Login step selection and project row adapted from whxinna-kmp LoginScreen.kt
 * (03050abd, MIT, Copyright (c) 2026 KazemiyaMione). No third-party sign-in client.
 * See wallet-sdk/src/main/assets/whxinna-kmp-{LICENSE.txt,DISCLAIMER.md}.
 */
package top.nyqking.kb.ui

import androidx.activity.compose.LocalActivity
import androidx.annotation.Keep
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.nyqking.wallet.AlipayCashier
import top.nyqking.wallet.BathState
import top.nyqking.wallet.BathStage
import top.nyqking.wallet.BathWaterAccess
import top.nyqking.wallet.BathWork
import top.nyqking.wallet.Cashier
import top.nyqking.wallet.PhoneBindingAccess
import top.nyqking.wallet.ProjectItem
import top.nyqking.wallet.WalletAccess
import top.nyqking.wallet.WalletController
import top.nyqking.wallet.WalletLogin
import top.nyqking.wallet.WalletProblem

private val LocalWalletAccess = staticCompositionLocalOf<WalletAccess?> { null }
internal val LocalWalletCashier = staticCompositionLocalOf<Cashier?> { null }

// Overlapping sheets, the external cashier and an ongoing order can outlive each other.
// Each composition releases only its own hold, even on account change or disposal.
private val LocalNoticeHolds = staticCompositionLocalOf<androidx.compose.runtime.MutableIntState?> { null }

@Composable
internal fun HoldCampusNotices(held: Boolean) {
    val holds = LocalNoticeHolds.current ?: return
    if (held) DisposableEffect(holds) {
        holds.intValue++
        onDispose { holds.intValue-- }
    }
}

@Composable
internal fun campusNoticesHeld() = (LocalNoticeHolds.current?.intValue ?: 0) > 0

/** Call around ScheduleHost only from the host's trusted, account-scoped composition. */
@Keep
@Composable
fun ProvideZhuliWallet(access: WalletAccess?, content: @Composable () -> Unit) {
    val login = access?.login?.collectAsState()?.value
    val scans = remember(access, login) {
        if (access is BathWaterAccess && login is WalletLogin.Connected) BathScanHandoff(access, login) else null
    }
    val holds = remember(access) { mutableIntStateOf(0) }
    CompositionLocalProvider(LocalWalletAccess provides access, LocalBathHandoff provides scans,
        LocalNoticeHolds provides holds, content = content)
}

// The optional build retains the injection boundary even before a partner is linked.
@Keep
@Composable
internal fun rememberZhuliPanel(profile: String?, foreground: Boolean, resumeCount: Int, connectivity: Int = 0): ZhuliPanel? {
    val access = LocalWalletAccess.current ?: return null
    if (profile.isNullOrBlank() || profile != access.profile) return null
    val activity = LocalActivity.current ?: return null
    return key(access, profile) {
        val login by access.login.collectAsState()
        val current = login
        val scope = rememberCoroutineScope()
        var working by remember { mutableStateOf(false) }
        var error by remember(login) { mutableStateOf(false) }
        var feedback by remember(login) { mutableStateOf<String?>(null) }
        var chosen by remember { mutableStateOf<String?>(null) }
        val inFront by rememberUpdatedState(foreground)
        fun perform(action: suspend () -> Unit) {
            if (working || !inFront || activity.isFinishing || activity.isDestroyed) return
            working = true
            error = false
            feedback = null
            scope.launch {
                try {
                    if (access.profile == profile && access.login.value === current) {
                        action()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                } finally {
                    working = false
                }
            }
        }
        HoldCampusNotices(working)
        val disconnect: () -> Unit = { perform { access.disconnect() } }
        val colors = LocalKbColors.current
        val summaryError: @Composable () -> Unit = {
            if (error) Text("暂时无法完成住理认证，请重试", color = colors.mustInk, fontSize = 13.sp)
        }
        when {
            current is WalletLogin.Connected && chosen != null && chosen != current.owner.project ->
                ZhuliPanel(current, showRecharge = false, summary = {
                    Text("住理项目与所选项目不一致", color = colors.mustInk)
                    TextButton(onClick = disconnect, enabled = !working) { Text("退出住理") }
                })
            current is WalletLogin.Connected -> key(current) {
                val controller = remember {
                    WalletController(current.owner, access) {
                        current.owner.takeIf { access.profile == profile && access.login.value === current }
                    }
                }
                val state by controller.state.collectAsState()
                val connectedScope = rememberCoroutineScope()
                val cashier = LocalWalletCashier.current ?: remember(activity) { AlipayCashier(activity) }
                LaunchedEffect(foreground, resumeCount) {
                    if (!foreground) return@LaunchedEffect
                    if (!controller.state.value.unresolved) controller.refresh()
                    // Do not restart/cancel the running lookup when it receives CREDITED:
                    // its last step must still fetch the authoritative new balance.
                    controller.state.map { it.unresolved }.distinctUntilChanged().collect { pending ->
                        if (pending) controller.poll()
                    }
                }
                var observedNetwork by remember { mutableIntStateOf(connectivity) }
                LaunchedEffect(connectivity, foreground, state.busy, state.unresolved) {
                    if (!foreground || observedNetwork == connectivity || state.busy) return@LaunchedEffect
                    observedNetwork = connectivity
                    // Never restart a payment or interfere with an in-flight reconciliation.
                    if (!state.unresolved && state.balance?.availableFen == null &&
                        state.problem in setOf(WalletProblem.BALANCE, WalletProblem.OFFERS)) {
                        kotlinx.coroutines.delay(500)
                        if (!controller.state.value.unresolved && !controller.state.value.busy) controller.refresh()
                    }
                }
                val recheck: () -> Unit = { connectedScope.launch { controller.checkOrder() } }
                val canUse = foreground && !working && !state.busy
                // A mismatched owner may still refresh or sign out, but never create or pay an order.
                val canTransact = canUse && state.problem != WalletProblem.IDENTITY
                val water = remember(access, current) { (access as? BathWaterAccess)?.waterFor(current) }
                val bath = water?.state?.collectAsState()?.value ?: BathState()
                val sending = bath.work == BathWork.STARTING || bath.work == BathWork.ENDING
                HoldCampusNotices(state.busy || state.unresolved || bath.busy || bath.unresolved)
                if (water != null) {
                    // A resume, new connection or account restoration can only read orders.
                    DisposableEffect(water, foreground) {
                        onDispose { water.leave() }
                    }
                    LaunchedEffect(water, foreground, resumeCount, connectivity) {
                        if (foreground && access.login.value === current) water.checkOrder()
                    }
                    LaunchedEffect(water, foreground, bath.use?.stage, bath.problem) {
                        val phase = bath.use?.stage ?: return@LaunchedEffect
                        if (!foreground || !bath.unresolved || bath.problem != null ||
                            phase == BathStage.OTHER || phase == BathStage.REVIEW_RECEIPT) return@LaunchedEffect
                        // Keep an active on-screen fee current. Other states get bounded read-only
                        // checks, then wait for the user or a foreground/network transition.
                        var reads = 0
                        while (phase == BathStage.ACTIVE || reads < 6) {
                            delay(when {
                                phase == BathStage.ACTIVE -> 15_000L
                                reads < 3 -> 3_000L
                                else -> 10_000L
                            })
                            if (access.login.value !== current || water.state.value.use?.stage != phase) break
                            water.checkOrder()
                            reads++
                        }
                    }
                    LaunchedEffect(water, foreground, bath.use?.terminal) {
                        if (foreground && bath.use?.terminal == true && !controller.state.value.unresolved) {
                            controller.refresh()
                        }
                    }
                }
                ZhuliPanel(
                    identity = current,
                    exit = disconnect.takeIf { canUse && !sending },
                    device = if (access is top.nyqking.wallet.BathDeviceAccess) ({
                        BathDeviceButton(access, current, canTransact && !state.unresolved,
                            water, bath, foreground && !working && state.problem != WalletProblem.IDENTITY)
                    }) else null,
                    chargeEnabled = canTransact && !state.unresolved && !sending && !bath.unresolved,
                    summary = {
                        ConnectedBalance(
                            current.project, state, canUse,
                            refresh = { connectedScope.launch { controller.refresh() } },
                            checkOrder = recheck,
                        )
                        if (water != null) BathSummary(bath)
                        summaryError()
                    },
                    // A provider with read-only access must still hand recharge over to the official app.
                    // An actual in-app service (Whxinna) always keeps the native flow available, including custom amounts.
                    recharge = if (!access.supportsInAppRecharge && !state.busy && !state.unresolved &&
                        state.offers.isEmpty() && state.settlement == null) null else ({ dismiss ->
                        RechargeContent(
                            project = current.project, state = state, enabled = canTransact,
                            checkOrder = recheck, dismiss = dismiss,
                            onRecharge = { offer ->
                                if (canTransact) connectedScope.launch {
                                    controller.pay(offer) { checkout ->
                                        check(inFront && !activity.isFinishing && !activity.isDestroyed)
                                        cashier.open(checkout)
                                    }
                                }
                            },
                            onCustomRecharge = if (access.supportsInAppRecharge) ({ amountFen ->
                                if (canTransact) connectedScope.launch {
                                    controller.payCustom(amountFen) { checkout ->
                                        check(inFront && !activity.isFinishing && !activity.isDestroyed)
                                        cashier.open(checkout)
                                    }
                                }
                            }) else null,
                        )
                    }),
                )
            }
            else -> {
                val needsProjectBind = current is WalletLogin.ChooseProject
                val needsAuthBindPhone = current == WalletLogin.VerifyPhone
                val phoneBinding = access as? PhoneBindingAccess
                val loginStep = when {
                    needsProjectBind -> "选择住理项目"
                    needsAuthBindPhone -> "前往住理验证手机"
                    else -> if (access.supportsInAppRecharge) "支付宝授权登录住理" else "登录住理"
                }
                var passwordSheet by remember(current) { mutableStateOf(false) }
                var picking by remember(current) { mutableStateOf(needsProjectBind) }
                HoldCampusNotices(passwordSheet || picking || needsAuthBindPhone)
                var bindMode by remember(current) { mutableIntStateOf(0) }
                var bindPhone by remember(current) { mutableStateOf("") }
                var smsCode by remember(current) { mutableStateOf("") }
                var bindPassword by remember(current) { mutableStateOf("") }
                var codeRequested by remember(current) { mutableStateOf(false) }
                LaunchedEffect(current) { if (current == WalletLogin.SignedOut) chosen = null }
                ZhuliPanel(current, showRecharge = false, summary = {
                    if (current == WalletLogin.VerifyPhone && phoneBinding != null) {
                        Text("首次支付宝登录 · 绑定手机号", color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("请选择验证方式，绑定后自动登录。", color = colors.muted, fontSize = 13.sp, lineHeight = 19.sp)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("短信验证码绑定", "账号密码绑定").forEachIndexed { index, label ->
                                androidx.compose.material3.FilterChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colors.accentSoft, selectedLabelColor = colors.accent,
                                    ),
                                    selected = bindMode == index, enabled = foreground && !working, onClick = {
                                    if (bindMode != index) bindPassword = ""
                                    bindMode = index
                                    feedback = null
                                }, label = {
                                    Text(
                                        label,
                                        color = if (bindMode == index) colors.accent else colors.muted,
                                        fontWeight = if (bindMode == index) FontWeight.Bold else FontWeight.Normal,
                                    )
                                })
                            }
                        }
                        OutlinedTextField(
                            value = bindPhone, onValueChange = { bindPhone = it }, singleLine = true,
                            enabled = foreground && !working, label = { Text("手机号") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                        if (bindMode == 0) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = smsCode, onValueChange = { smsCode = it }, singleLine = true,
                                    enabled = foreground && !working, label = { Text("短信验证码") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                                )
                                TextButton(
                                    enabled = foreground && !working && bindPhone.isNotBlank(),
                                    onClick = { perform { phoneBinding.sendBindCode(bindPhone); codeRequested = true } },
                                ) { Text(if (working) "正在处理…" else "获取验证码") }
                            }
                            OutlinedTextField(
                                value = bindPassword, onValueChange = { bindPassword = it }, singleLine = true,
                                enabled = foreground && !working, label = { Text("设置/确认登录密码（可选）") },
                                shape = RoundedCornerShape(14.dp),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = foreground && !working && bindPhone.isNotBlank() && smsCode.isNotBlank(),
                                onClick = { perform({ phoneBinding.bindPhoneByCode(bindPhone, smsCode, bindPassword) }) },
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text(if (working) "正在绑定…" else "绑定并登录") }
                        } else {
                            OutlinedTextField(
                                value = bindPassword, onValueChange = { bindPassword = it }, singleLine = true,
                                enabled = foreground && !working, label = { Text("住理登录密码（6 位）") },
                                shape = RoundedCornerShape(14.dp),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = foreground && !working && bindPhone.isNotBlank() && bindPassword.isNotBlank(),
                                onClick = { perform({ phoneBinding.bindPhoneByPassword(bindPhone, bindPassword) }) },
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text(if (working) "正在绑定…" else "绑定并登录") }
                        }
                        if (codeRequested) Text("已请求短信验证码，请查收。", color = colors.muted, fontSize = 13.sp)
                        TextButton(onClick = disconnect, enabled = !working) { Text("取消关联") }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("钱包未连接", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                                Text(when (current) {
                                    is WalletLogin.ChooseProject -> "选择所在校区，查看对应的洗浴钱包。"
                                    WalletLogin.VerifyPhone -> "验证手机号后即可查看余额。"
                                    else -> if (access.supportsInAppRecharge) "登录后可查余额、扫码洗浴和充值。" else "登录后可查看洗浴余额。"
                                }, color = colors.muted, fontSize = 13.sp, lineHeight = 19.sp)
                            }
                            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shape = RoundedCornerShape(15.dp),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                                enabled = foreground && !working, onClick = {
                                when (current) {
                                    is WalletLogin.ChooseProject -> picking = true
                                    WalletLogin.VerifyPhone -> perform { access.verifyPhone(activity) }
                                    else -> perform { access.signIn(activity) }
                                }
                            }) { Text(if (working) "正在处理…" else loginStep) }
                            if (current == WalletLogin.SignedOut && access is top.nyqking.wallet.PasswordLoginAccess) {
                                TextButton(enabled = foreground && !working,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = colors.accent),
                                    onClick = { passwordSheet = true }) { Text("手机号密码登录") }
                                if (passwordSheet) PasswordLoginSheet(access, foreground) { passwordSheet = false }
                            }
                        }
                        if (current == WalletLogin.VerifyPhone) {
                            Text("请在住理提供的页面完成验证。", color = colors.muted, fontSize = 13.sp)
                            TextButton(onClick = disconnect, enabled = !working) { Text("取消关联") }
                        }
                    }
                    feedback?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
                    if (picking && current is WalletLogin.ChooseProject) {
                        KbSheet({ picking = false }, secure = true) {
                            Text("选择住理项目", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.text)
                            Spacer(Modifier.height(8.dp))
                            Text("请核对学校和校区，余额和充值将使用所选项目。", color = colors.muted, fontSize = 13.sp)
                            if (current.choices.isEmpty()) Text("暂无可关联的项目", color = colors.muted)
                            current.choices.forEach { project ->
                                Spacer(Modifier.height(10.dp))
                                ProjectBindItemCard(project, working || !foreground) {
                                    perform {
                                        chosen = project.id
                                        access.bindProject(project.id)
                                    }
                                }
                            }
                            summaryError()
                            TextButton(onClick = disconnect, enabled = !working) { Text("退出住理") }
                        }
                    } else summaryError()
                })
            }
        }
    }
}

@Composable
private fun ProjectBindItemCard(project: ProjectItem, isLoading: Boolean, onBind: () -> Unit) {
    val c = LocalKbColors.current
    Surface(color = c.surfaceSubtle, shape = RoundedCornerShape(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = c.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = listOf(project.areaName, project.address)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Button(onClick = onBind, enabled = !isLoading) { Text("绑定") }
        }
    }
}

@Composable
internal fun ZhuliAttribution() {
    val c = LocalKbColors.current
    val context = LocalContext.current
    val license = remember { context.assets.open("whxinna-kmp-LICENSE.txt").bufferedReader().use { it.readText() } }
    Spacer(Modifier.height(18.dp))
    HorizontalDivider(color = c.divider)
    Spacer(Modifier.height(18.dp))
    Text("住理登录、项目选择与钱包", color = c.text, fontWeight = FontWeight.SemiBold)
    Text("第三方学习项目，未获厂商授权。", color = c.muted, fontSize = 13.sp)
    Spacer(Modifier.height(12.dp))
    Text(license, color = c.muted, fontSize = 12.sp, lineHeight = 18.sp)
}
