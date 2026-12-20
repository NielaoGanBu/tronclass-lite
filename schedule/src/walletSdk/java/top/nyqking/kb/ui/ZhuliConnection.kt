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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.nyqking.wallet.AlipayCashier
import top.nyqking.wallet.Cashier
import top.nyqking.wallet.ProjectItem
import top.nyqking.wallet.WalletAccess
import top.nyqking.wallet.WalletController
import top.nyqking.wallet.WalletLogin

private val LocalWalletAccess = staticCompositionLocalOf<WalletAccess?> { null }
internal val LocalWalletCashier = staticCompositionLocalOf<Cashier?> { null }

/** Call around ScheduleHost only from the host's trusted, account-scoped composition. */
@Keep
@Composable
fun ProvideZhuliWallet(access: WalletAccess, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalWalletAccess provides access, content = content)
}

// The optional build retains the injection boundary even before a partner is linked.
@Keep
@Composable
internal fun rememberZhuliPanel(profile: String?, foreground: Boolean, resumeCount: Int): ZhuliPanel? {
    val access = LocalWalletAccess.current ?: return null
    if (profile.isNullOrBlank() || profile != access.profile) return null
    val activity = LocalActivity.current ?: return null
    return key(access, profile) {
        val login by access.login.collectAsState()
        val current = login
        val scope = rememberCoroutineScope()
        var working by remember { mutableStateOf(false) }
        var error by remember(login) { mutableStateOf(false) }
        var chosen by remember { mutableStateOf<String?>(null) }
        val inFront by rememberUpdatedState(foreground)
        fun perform(action: suspend () -> Unit) {
            if (working || !inFront || activity.isFinishing || activity.isDestroyed) return
            working = true
            error = false
            scope.launch {
                try {
                    if (access.profile == profile && access.login.value === current) action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                } finally {
                    working = false
                }
            }
        }
        val disconnect: () -> Unit = { perform { access.disconnect() } }
        val colors = LocalKbColors.current
        val summaryError: @Composable () -> Unit = {
            if (error) Text("暂时无法完成住理认证，请重试", color = colors.mustInk, fontSize = 13.sp)
        }
        when {
            current is WalletLogin.Connected && chosen != null && chosen != current.owner.project ->
                ZhuliPanel(current, summary = {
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
                val recheck: () -> Unit = { connectedScope.launch { controller.checkOrder() } }
                val canUse = foreground && !working && !state.busy
                ZhuliPanel(
                    identity = current,
                    summary = {
                        ConnectedBalance(
                            current.project, state, canUse,
                            refresh = { connectedScope.launch { controller.refresh() } },
                            checkOrder = recheck, disconnect = disconnect,
                        )
                        summaryError()
                    },
                    // A provider with read-only access must still hand recharge over to the official app.
                    recharge = if (!state.busy && !state.unresolved && state.offers.isEmpty() && state.settlement == null) null else ({ dismiss ->
                        RechargeContent(current.project, state, canUse, recheck, dismiss) { offer ->
                            if (canUse) connectedScope.launch {
                                controller.pay(offer) { checkout ->
                                    check(inFront && !activity.isFinishing && !activity.isDestroyed)
                                    cashier.open(checkout)
                                }
                            }
                        }
                    }),
                )
            }
            else -> {
                val needsProjectBind = current is WalletLogin.ChooseProject
                val needsAuthBindPhone = current == WalletLogin.VerifyPhone
                val loginStep = when {
                    needsProjectBind -> "选择住理项目"
                    needsAuthBindPhone -> "前往住理验证手机"
                    else -> "登录住理"
                }
                var picking by remember(current) { mutableStateOf(needsProjectBind) }
                LaunchedEffect(current) { if (current == WalletLogin.SignedOut) chosen = null }
                ZhuliPanel(current, summary = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("钱包未连接", color = colors.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(enabled = foreground && !working, onClick = {
                            when (current) {
                                is WalletLogin.ChooseProject -> picking = true
                                WalletLogin.VerifyPhone -> perform { access.verifyPhone(activity) }
                                else -> perform { access.signIn(activity) }
                            }
                        }) { Text(if (working) "正在处理…" else loginStep) }
                    }
                    if (current == WalletLogin.VerifyPhone) {
                        Text("请在住理提供的页面完成验证。", color = colors.muted, fontSize = 13.sp)
                        TextButton(onClick = disconnect, enabled = !working) { Text("取消关联") }
                    }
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
    Text("KazemiyaMione/whxinna-kmp", color = c.text, fontWeight = FontWeight.SemiBold)
    Text("03050abd · 适配登录步骤、项目选择与钱包。第三方学习项目，未获厂商授权。", color = c.muted, fontSize = 13.sp)
    Spacer(Modifier.height(12.dp))
    Text(license, color = c.muted, fontSize = 12.sp, lineHeight = 18.sp)
}
