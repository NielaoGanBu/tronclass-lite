package top.nyqking.kb.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.ZhuliWallet.money
import top.nyqking.wallet.*

private const val FALLBACK = "请按设备提示使用现场按键，或在官方住理生活中操作。"

internal fun BathProblem.hint() = when (this) {
    BathProblem.NETWORK -> "暂时无法核对住理服务。请检查网络后重试。"
    BathProblem.IDENTITY -> "登录状态已变化，请返回原住理账号和项目核对用水。"
    BathProblem.STORAGE -> "无法安全保存或读取用水记录，已暂停下单。请在官方住理生活核对。"
    BathProblem.DEVICE -> "无法核实设备编号。请核对校区、设备和二维码。"
    BathProblem.PROJECT -> "住理项目或设备归属信息不完整。请核对住理账号绑定的学校，重新登录后再扫码。"
    BathProblem.UNSUPPORTED -> "未确认此设备支持联网洗浴。蓝牙专用设备需使用官方方式。$FALLBACK"
    BathProblem.BUSY -> "设备仍在用水，未下单。请等本次用水结束后再试。"
    BathProblem.RESERVED -> "设备已被预约或占用，请换一台设备。"
    BathProblem.OFFLINE -> "设备当前离线，未下单。请等设备联网后再试。"
    BathProblem.MAINTENANCE -> "设备正在维护，请换一台设备。"
    BathProblem.REPAIR -> "设备正在维修，请换一台设备。"
    BathProblem.INCOMPLETE_STATUS -> "住理没有返回完整的实时用水状态，未下单。请重新核对设备。"
    BathProblem.UNAVAILABLE -> "住理返回的设备状态无法识别，未下单。请重新核对设备。"
    BathProblem.PRICE -> "无法确认完整计费规则。$FALLBACK"
    BathProblem.PAYMENT -> "此设备未提供可核实的余额扣费方式，不会开通免密。$FALLBACK"
    BathProblem.INSUFFICIENT -> "可用余额不足，请先充值，再重新核对设备。"
    BathProblem.PENDING_PAY -> "该账号有待支付订单，请先在官方住理生活核对。"
    BathProblem.CHANGED -> "设备或价格有变化，或本次确认已过期。请重新核对。"
    BathProblem.OTHER_ORDER -> "存在其他或多笔订单，请在官方住理生活核对并处理。"
    BathProblem.UNCONFIRMED -> "服务返回的信息不完整或不匹配，无法确认结果。请在官方住理生活核对。"
}

internal fun BathUse.title() = when (stage) {
    BathStage.ACTIVE -> "正在用水"
    BathStage.START_UNKNOWN -> "开水结果待核对"
    BathStage.WAITING_START -> "等待设备响应"
    BathStage.END_UNKNOWN -> "停水结果待核对"
    BathStage.SETTLING -> "已结束 · 费用待核对"
    BathStage.NEED_PAY -> "订单待支付"
    BathStage.FINISHED -> "用水已结算"
    BathStage.CANCELLED -> "订单已取消"
    BathStage.REFUND -> "订单退款"
    BathStage.OTHER -> "已有订单待核对"
    BathStage.REVIEW_RECEIPT -> "核对同设备账单"
}

private fun BathUse.feeText(): String {
    val amount = feeFen
    return when {
        stage == BathStage.FINISHED && amount != null -> "实际结算  ¥${money(amount)}"
        stage == BathStage.REVIEW_RECEIPT && amount != null -> "待核对账单  ¥${money(amount)}"
        stage == BathStage.CANCELLED || stage == BathStage.REFUND -> "扣款与退款请核对官方账单"
        stage == BathStage.NEED_PAY -> "请在官方住理生活完成核对"
        amount != null -> "账单暂计  ¥${money(amount)}"
        else -> "费用待住理账单确认"
    }
}

@Composable
internal fun BathSummary(state: BathState) {
    val c = LocalKbColors.current
    val use = state.use
    // Device lookup and connectivity errors belong to the scanner, not the wallet.
    if (use == null && state.problem != BathProblem.STORAGE) return
    Surface(
        Modifier.fillMaxWidth().padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(14.dp), color = if (use?.terminal == true) c.accentSoft else c.mustSoft,
    ) {
        val text = when {
            use == null -> BathProblem.STORAGE.hint()
            use.stage == BathStage.OTHER -> BathProblem.OTHER_ORDER.hint()
            !use.terminal && state.problem != null -> "用水状态待核对，可能仍在计费"
            else -> "${use.title()}  ·  ${use.feeText()}"
        }
        Text(text, Modifier.padding(12.dp), color = if (use?.terminal == true) c.accent else c.mustInk,
            fontWeight = FontWeight.SemiBold, lineHeight = 20.sp, fontSize = 14.sp)
    }
}

@Composable
internal fun BathDeviceInfo(device: BathDevice, preview: BathPreview?) {
    val c = LocalKbColors.current
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = c.surfaceSubtle) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(device.name, color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (device.location.isNotBlank()) Text(device.location, color = c.text, fontSize = 14.sp)
            Text("设备编号  ${device.id}", color = c.text, style = TabNumStyle, fontSize = 16.sp)
            Text("设备状态  ${device.status}", color = if (device.status == "正常") c.accent else c.mustInk, fontSize = 14.sp)
            preview?.terms?.let { terms ->
                HorizontalDivider(Modifier.padding(vertical = 5.dp), color = c.divider)
                Text("¥${money(terms.unitPriceFen.toLong())} / ${terms.unit}", color = c.text,
                    style = TabNumStyle, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("住理余额扣费  ·  可用 ¥${money(terms.balanceFen.toLong())}", color = c.text, fontSize = 14.sp)
                Text("预扣 ¥${money(terms.preDeductFen.toLong())}  ·  最低余额 ¥${money(terms.minimumFen.toLong())}",
                    color = c.muted, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
    preview?.block?.let { Text(it.hint(), color = c.mustInk, fontSize = 14.sp, lineHeight = 21.sp) }
}

@Composable
internal fun BathOrderContent(
    use: BathUse, state: BathState, foreground: Boolean,
    onCheck: () -> Unit, onConfirmReceipt: () -> Unit, onEnd: () -> Unit, onDismiss: () -> Unit,
    showWalletReturn: Boolean = true,
) {
    val c = LocalKbColors.current
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = c.surfaceSubtle) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (use.deviceId.isNotBlank()) Text("设备编号  ${use.deviceId}", style = TabNumStyle, color = c.text)
            use.createdAt?.let { Text("下单时间  $it", color = c.text, fontSize = 14.sp) }
            Text(use.feeText(), color = c.text, style = TabNumStyle, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            if (use.walletPayment) Text("住理余额扣费", color = c.muted, fontSize = 14.sp)
            else if (use.canEnd || use.stage == BathStage.FINISHED) {
                Text("请在住理账单核实实际扣费方式。", color = c.mustInk, fontSize = 14.sp)
            }
            if (!use.terminal) Text("最终金额以住理结算账单为准。", color = c.muted, fontSize = 13.sp)
        }
    }
    state.problem?.let {
        val message = if (it == BathProblem.NETWORK) "订单状态未更新，请联网后核对。" else it.hint()
        Text(message, color = c.mustInk, fontSize = 14.sp, lineHeight = 20.sp)
    }
    val ready = foreground && !state.busy
    if (use.terminal) {
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(if (showWalletReturn) "完成" else "继续扫码") }
        return
    }
    if (use.canEnd) {
        Button(onClick = onEnd, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.must, contentColor = androidx.compose.ui.graphics.Color.White)) {
            Text(if (state.work == BathWork.ENDING) "正在请求结束…" else "结束用水",
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
    val note = when {
        state.work == BathWork.ENDING -> "正在核对结束结果。收到结算确认前，请在现场确认水流。"
        state.work == BathWork.STARTING -> "正在核对开水结果，请勿重复操作。"
        use.stage == BathStage.SETTLING -> "住理已确认订单结束，实扣金额尚未返回。"
        use.stage == BathStage.NEED_PAY -> "请在官方住理生活核实是否已停水并处理账单。"
        use.stage == BathStage.OTHER -> "未发起新订单。请先核对当前账号的用水情况。"
        use.stage == BathStage.REVIEW_RECEIPT -> "未收到原订单号。请在官方住理生活核实这笔账单的设备、下单时间和金额，确认已停水后再认领。信息不符请勿确认。"
        use.canEnd && state.problem == null -> "关闭页面不会停水。请在离开前结束用水并核对结算。"
        else -> "可能仍在计费，请勿重复开水。请核对订单、现场水流，必要时用现场按键或官方住理生活结束用水。"
    }
    Text(note, color = c.mustInk, fontSize = 14.sp, lineHeight = 21.sp)
    if (use.stage == BathStage.REVIEW_RECEIPT) {
        Button(onClick = onConfirmReceipt, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            Text("我已在住理核实这笔账单")
        }
    }
    OutlinedButton(onClick = onCheck, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("核对用水订单")
    }
    if (showWalletReturn) TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("返回钱包") }
}
