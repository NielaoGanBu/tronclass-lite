/*
 * Adapted from KazemiyaMione/whxinna-kmp ProfileScreen.kt (03050abd), balance summary
 * and RechargeBottomSheet. MIT, Copyright (c) 2026 KazemiyaMione.
 * See wallet-sdk/src/main/assets/whxinna-kmp-{LICENSE.txt,DISCLAIMER.md}.
 */
package top.nyqking.kb.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import top.nyqking.kb.ZhuliWallet.money
import top.nyqking.wallet.ProjectItem
import top.nyqking.wallet.RechargeQuotaItem
import top.nyqking.wallet.Settlement
import top.nyqking.wallet.WalletProblem
import top.nyqking.wallet.WalletState

private val queryTime = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

@Composable
internal fun ConnectedBalance(
    project: ProjectItem, state: WalletState, enabled: Boolean,
    refresh: () -> Unit, checkOrder: () -> Unit,
) {
    val c = LocalKbColors.current
    val details = state.balance?.details
    val ink = Color.White
    val quiet = Color(0xFFE0F2FF)
    val start = if (c.dark) Color(0xFF172F57) else Color(0xFF173E94)
    val end = if (c.dark) Color(0xFF125772) else Color(0xFF086C99)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(start, end)))
            .drawBehind {
                val w = size.width
                val h = size.height
                fun wave(y: Float, shift: Float, alpha: Float) {
                    val path = Path().apply {
                        moveTo(0f, h * y)
                        cubicTo(w * .46f, h * (y - shift), w * .63f, h * (y + shift), w, h * (y - .32f))
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(path, Color(0xFF8EF5F3).copy(alpha = alpha))
                }
                wave(.83f, -.23f, .10f)
                wave(.92f, .28f, .12f)
                drawCircle(ink.copy(alpha = .12f), 6.dp.toPx(), Offset(.90f * w, .46f * h))
                drawCircle(ink.copy(alpha = .15f), 3.dp.toPx(), Offset(.84f * w, .38f * h))
            }.padding(start = 16.dp, end = 14.dp, bottom = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(project.name, Modifier.weight(1f), color = quiet, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = refresh, enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("刷新余额", color = if (enabled) ink else quiet.copy(alpha = .72f), fontSize = 13.sp)
            }
        }
        Text("可用余额", fontSize = 13.sp, color = quiet)
        val available = state.balance?.availableFen
        if (available != null) {
            val amount = money(available)
            Text("$amount 元", style = TabNumStyle, color = ink,
                fontWeight = FontWeight.Bold, fontSize = (if (amount.length > 8) 26 else 34).sp, lineHeight = 42.sp)
        } else Text(if (state.busy) "查询中…" else "暂未取得余额", color = ink,
            fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 42.sp)
        if (details != null) FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            details.giftBalanceFen?.let { Text("补贴 ¥${money(it)}", color = ink, fontSize = 13.sp) }
            details.cashCouponCount?.let { Text("代金券 $it 张", color = ink, fontSize = 13.sp) }
            details.frozenBalanceFen?.takeIf { it > 0L }?.let { Text("冻结 ¥${money(it)}", color = ink, fontSize = 13.sp) }
        }
    }
    state.queriedAt?.let {
        val stamp = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(queryTime)
        Text("更新于 $stamp", Modifier.padding(top = 8.dp), color = c.muted, fontSize = 12.sp, style = TabNumStyle)
    }
    SettlementNote(state)
    if (state.unresolved) OutlinedButton(onClick = checkOrder, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text("核对订单")
    }
}

@Composable
private fun AmountGrid(labels: List<String>, selected: Int, enabled: Boolean, choose: (Int) -> Unit) {
    val c = LocalKbColors.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            LocalDensity.current.fontScale > 1.25f || labels.any { it.length > 18 } -> 1
            labels.any { it.length > 7 } || maxWidth < 300.dp -> 2
            else -> 3
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            labels.indices.chunked(columns).forEach { indices ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    indices.forEach { i ->
                        val active = i == selected
                        val shape = RoundedCornerShape(14.dp)
                        Box(Modifier.weight(1f).clip(shape)
                            .background(if (active) c.accentSoft else c.surfaceSubtle)
                            .border(if (active) 2.dp else 1.dp, if (active) c.accent else c.border, shape)
                            .selectable(selected = active, enabled = enabled, role = Role.RadioButton) { choose(i) }
                            .heightIn(min = 62.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center) {
                            Text(labels[i], style = TabNumStyle, textAlign = TextAlign.Center,
                                lineHeight = 21.sp, fontSize = if (labels[i].length > 7) 15.sp else 18.sp,
                                color = if (active) c.accent else c.text, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (indices.size > 1) repeat(columns - indices.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun SettlementNote(state: WalletState) {
    val colors = LocalKbColors.current
    val message = when {
        state.problem == WalletProblem.IDENTITY -> "余额归属不符，请退出住理后重新关联"
        state.awaitingOrder -> "充值订单结果待核实，请勿重复支付，可稍后核对或退出住理后查账单"
        state.problem == WalletProblem.RECEIPT -> "订单核对未通过，请在住理核实，勿重复支付"
        state.settlement == Settlement.CREDITED && state.balance?.availableFen == null -> "充值已到账，余额待刷新"
        state.settlement == Settlement.CREDITED -> "充值已到账"
        state.settlement == Settlement.CLOSED -> "充值订单已关闭"
        state.settlement == Settlement.PAID -> "已支付，等待住理入账"
        state.settlement == Settlement.PENDING -> "支付结果待核实，请勿重复支付"
        state.problem == WalletProblem.OFFERS -> "暂时无法获取充值档位，请稍后重试"
        state.problem == WalletProblem.CREATE -> "充值订单未创建成功，可修改金额后重试"
        else -> null
    }
    val credited = state.settlement == Settlement.CREDITED && state.problem == null
    if (message != null) Text(
        message, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            .background(if (state.problem != null) colors.mustSoft else if (credited) Color(0xff15835f).copy(alpha = .12f) else colors.accentSoft, RoundedCornerShape(12.dp))
            .padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 13.sp, lineHeight = 19.sp,
        color = when {
            state.problem != null -> colors.mustInk
            credited -> if (colors.dark) Color(0xff81E4C1) else Color(0xff086344)
            else -> colors.text
        },
    )
}

@Composable
internal fun RechargeContent(
    project: ProjectItem, state: WalletState, enabled: Boolean,
    checkOrder: () -> Unit, dismiss: () -> Unit, onRecharge: (RechargeQuotaItem) -> Unit,
    onCustomRecharge: ((Long) -> Unit)? = null,
) {
    val colors = LocalKbColors.current
    val quotas = state.offers
    val focus = LocalFocusManager.current
    var selected by remember(quotas) { mutableStateOf<RechargeQuotaItem?>(null) }
    var customAmount by remember(quotas) { mutableStateOf("") }
    var useCustom by remember(quotas) { mutableStateOf(false) }
    var confirming by remember(quotas) { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(state.unresolved) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("钱包充值（支付宝）", modifier = Modifier.weight(1f), color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (!submitted && !state.unresolved && state.problem != WalletProblem.IDENTITY) {
            Text(if (confirming) "2 / 2" else "1 / 2", color = colors.muted, style = TabNumStyle, fontSize = 13.sp)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(project.name, color = colors.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (!submitted && !state.unresolved) state.balance?.availableFen?.let {
            Text("余额 ¥${money(it)}", color = colors.muted, fontSize = 13.sp, style = TabNumStyle)
        }
    }
    if (state.unresolved) {
        SettlementNote(state)
        OutlinedButton(onClick = checkOrder, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("再次核对订单")
        }
        TextButton(onClick = dismiss) { Text("稍后再查") }
        return
    }
    if (state.problem == WalletProblem.IDENTITY) {
        SettlementNote(state)
        TextButton(onClick = dismiss) { Text("返回校园") }
        return
    }
    if (submitted && state.settlement != null) {
        SettlementNote(state)
        if (state.settlement == Settlement.CREDITED) {
            state.balance?.availableFen?.let {
                Text("当前可用余额 ${money(it)} 元", color = colors.accent, fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, style = TabNumStyle)
            }
        }
        Button(onClick = dismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp)) { Text("完成") }
        return
    }
    if (quotas.isEmpty() && onCustomRecharge == null) {
        Text(if (state.busy) "正在处理…" else "暂无可用充值档位，请在住理生活中核对。", color = colors.muted)
        return
    }
    val fixed = selected?.takeIf { !useCustom && it in quotas }
    val customFen = top.nyqking.kb.ZhuliWallet.cents(customAmount.trim())
    val amountFen = if (useCustom) customFen else fixed?.quotaFen
    if (quotas.isNotEmpty()) HorizontalDivider(color = colors.divider)
    if (confirming && amountFen != null) {
        Text("充值金额 ¥${money(amountFen)}", color = colors.accent, fontSize = 26.sp,
            modifier = Modifier.fillMaxWidth().background(colors.accentSoft, RoundedCornerShape(16.dp))
                .padding(20.dp), textAlign = TextAlign.Center,
            fontWeight = FontWeight.Bold, style = TabNumStyle)
        if (fixed != null && fixed.giftFen > 0 && !useCustom) Text("另赠 ¥${money(fixed.giftFen)}", color = colors.accent)
        Text("请核对学校和金额，付款后返回这里查看到账状态。", color = colors.muted, lineHeight = 20.sp)
        Button(
            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = enabled, onClick = {
                submitted = true
                confirming = false
                if (useCustom) onCustomRecharge?.invoke(amountFen) else fixed?.let(onRecharge)
            },
        ) { Text("确认并前往支付宝") }
        TextButton(modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = { confirming = false }) { Text("重新选择金额") }
    } else {
        if (quotas.isNotEmpty()) {
            Text("选择金额", color = colors.text, fontWeight = FontWeight.SemiBold)
            AmountGrid(
                quotas.map { quota ->
                    buildString {
                        append("¥").append(money(quota.quotaFen))
                        if (quota.giftFen > 0) append(" 送¥").append(money(quota.giftFen))
                        if (quota.label.isNotBlank()) append(" · ").append(quota.label)
                    }
                },
                if (useCustom) -1 else quotas.indexOf(selected), enabled,
            ) { i ->
                focus.clearFocus()
                selected = quotas[i]
                useCustom = false
                customAmount = ""
                confirming = false
            }
        }
        if (onCustomRecharge != null) {
            if (quotas.isEmpty()) {
                Text("快捷金额", color = colors.text, fontWeight = FontWeight.SemiBold)
                val quick = listOf(10, 20, 30, 50, 100)
                AmountGrid(quick.map { "¥$it" }, quick.indexOfFirst { useCustom && customFen == it * 100L }, enabled) { i ->
                    focus.clearFocus()
                    customAmount = quick[i].toString()
                    useCustom = true
                    selected = null
                    confirming = false
                }
            }
            OutlinedTextField(
                shape = RoundedCornerShape(14.dp),
                value = customAmount,
                onValueChange = {
                    customAmount = it
                    useCustom = it.isNotBlank()
                    selected = null
                    confirming = false
                },
                enabled = enabled,
                label = { Text(if (quotas.isEmpty()) "充值金额（元）" else "自定义金额（元）") },
                placeholder = { Text("例如 25 或 50.00") },
                singleLine = true,
                isError = useCustom && customFen == null,
                supportingText = { if (useCustom && customFen == null) Text("请输入大于 0、最多两位小数的金额") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            if (quotas.isEmpty() && state.problem == WalletProblem.OFFERS) {
                Text("暂未取得固定充值档位；仍可按自定义金额充值。", color = colors.muted, fontSize = 13.sp)
            }
        }
        Button(
            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            onClick = { focus.clearFocus(); confirming = true }, enabled = enabled && amountFen != null && amountFen > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("核对充值金额") }
    }
}
