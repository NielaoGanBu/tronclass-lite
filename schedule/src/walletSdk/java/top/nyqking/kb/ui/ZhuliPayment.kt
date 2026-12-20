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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
    refresh: () -> Unit, checkOrder: () -> Unit, disconnect: () -> Unit,
) {
    val colors = LocalKbColors.current
    val details = state.balance?.details
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceSubtle, contentColor = colors.text, modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(project.name, color = colors.muted, fontSize = 13.sp)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("可用余额", fontSize = 13.sp, color = colors.muted)
                    val available = state.balance?.availableFen
                    if (available != null) {
                        Text("${money(available)} 元", style = TabNumStyle, color = colors.accent,
                            fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    } else Text(if (state.busy) "查询中…" else "暂未取得余额", color = colors.muted)
                }
                if (details != null) Column(horizontalAlignment = Alignment.End) {
                    details.giftBalanceFen?.let { Text("补贴 ¥${money(it)}", fontSize = 13.sp, color = colors.muted) }
                    details.cashCouponCount?.let { Text("代金券 $it 张", fontSize = 13.sp, color = colors.muted) }
                    details.frozenBalanceFen?.takeIf { it > 0L }?.let {
                        Text("冻结 ¥${money(it)}", fontSize = 13.sp, color = colors.muted)
                    }
                }
            }
            state.queriedAt?.let {
                val stamp = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(queryTime)
                Text("住理查询 · $stamp", color = colors.muted, fontSize = 12.sp, style = TabNumStyle)
            }
            SettlementNote(state)
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = refresh, enabled = enabled) { Text("刷新余额") }
        if (state.unresolved) TextButton(onClick = checkOrder, enabled = enabled) { Text("核对订单") }
        TextButton(onClick = disconnect, enabled = enabled) { Text("退出住理") }
    }
}

@Composable
private fun SettlementNote(state: WalletState) {
    val colors = LocalKbColors.current
    val message = when {
        state.problem == WalletProblem.IDENTITY -> "余额归属不符，请退出住理后重新关联"
        state.awaitingOrder -> "充值订单结果待核实，请勿重复支付；可稍后核对或退出住理后查账单"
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
    if (message != null) Text(
        message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 13.sp, lineHeight = 19.sp,
        color = if (state.problem == WalletProblem.RECEIPT || state.problem == WalletProblem.IDENTITY) colors.mustInk else colors.text,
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
    var selected by remember(quotas) { mutableStateOf<RechargeQuotaItem?>(null) }
    var customAmount by remember(quotas) { mutableStateOf("") }
    var useCustom by remember(quotas) { mutableStateOf(false) }
    var confirming by remember(quotas) { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(state.unresolved) }
    Text("钱包充值（支付宝）", color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text(project.name, color = colors.muted, fontSize = 14.sp)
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
        Button(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("完成") }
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
        Text("充值金额 ¥${money(amountFen)}", color = colors.text, fontSize = 22.sp,
            fontWeight = FontWeight.Bold, style = TabNumStyle)
        if (fixed != null && fixed.giftFen > 0 && !useCustom) Text("另赠 ¥${money(fixed.giftFen)}", color = colors.accent)
        Text("请核对上方项目和金额。确认后拉起支付宝，支付结果由住理订单核实。", color = colors.muted, lineHeight = 20.sp)
        Button(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = enabled, onClick = {
                submitted = true
                confirming = false
                if (useCustom) onCustomRecharge?.invoke(amountFen) else fixed?.let(onRecharge)
            },
        ) { Text("确认并前往支付宝") }
        TextButton(enabled = enabled, onClick = { confirming = false }) { Text("重新选择金额") }
    } else {
        if (quotas.isNotEmpty()) {
            Text("选择金额", color = colors.text, fontWeight = FontWeight.SemiBold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quotas.forEach { quota ->
                    val chipText = buildString {
                        append("¥").append(money(quota.quotaFen))
                        if (quota.giftFen > 0) append(" 送¥").append(money(quota.giftFen))
                        if (quota.label.isNotBlank()) append(" · ").append(quota.label)
                    }
                    FilterChip(
                        selected = !useCustom && selected?.id == quota.id,
                        enabled = enabled,
                        onClick = {
                            selected = quota
                            useCustom = false
                            confirming = false
                        },
                        label = { Text(chipText) },
                    )
                }
            }
        }
        if (onCustomRecharge != null) {
            if (quotas.isEmpty()) {
                Text("快捷金额", color = colors.text, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(10, 20, 30, 50, 100).forEach { yuan ->
                        FilterChip(
                            selected = useCustom && customFen == yuan * 100L,
                            enabled = enabled,
                            onClick = {
                                customAmount = yuan.toString()
                                useCustom = true
                                selected = null
                                confirming = false
                            },
                            label = { Text("¥$yuan") },
                        )
                    }
                }
            }
            OutlinedTextField(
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
            onClick = { confirming = true }, enabled = enabled && amountFen != null && amountFen > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("核对充值金额") }
    }
}
