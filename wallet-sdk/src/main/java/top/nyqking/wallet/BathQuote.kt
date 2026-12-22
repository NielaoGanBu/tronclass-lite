package top.nyqking.wallet

import com.whxinna.kmp.model.DeviceInfo

internal class BathQuote(
    val preview: BathPreview,
    val network: Int = 0,
    private val ruleId: String = "",
) {
    fun unchanged(next: BathQuote): Boolean = preview.ready && next.preview.ready &&
        network == next.network && ruleId == next.ruleId && preview.terms == next.preview.terms &&
        preview.device.id == next.preview.device.id && preview.device.name == next.preview.device.name &&
        preview.device.location == next.preview.device.location
}

internal fun DeviceInfo.readyForWater(): Boolean =
    statusConfirmed && status == 1 && consumeStatus == 1 && repairStatus == 0 && appointmentStatus in 0..1

/** No implicit "network 1" fallback and no BLE, local commands or alternate transport retry. */
internal fun DeviceInfo.waterNetwork(): Int? {
    val channel = preferredConsumeNetType
    if (channel !in waterNetworks) return null
    if (primaryConsumeNetType == 4 && channel !in netModules) return null
    if (channel != primaryConsumeNetType && channel != netType && channel !in netModules) return null
    if (netModules.isNotEmpty() && channel !in netModules) return null
    return channel
}

// Like the upstream room finder, ask only for showers in the exact room
// returned by the project. Do not search other rooms or use the first match.
private suspend fun WhxinnaWalletAccess.listedAsBath(
    login: WalletLogin.Connected, info: DeviceInfo,
): Boolean {
    if (listOf(info.buildingId, info.floorId, info.roomId).any { it.isBlank() || it == "0" }) return false
    val match = waterCall(login) {
        listRoomDevices(info.buildingId, info.floorId, info.roomId, type = "bath")
    }.singleOrNull { it.deviceId == info.deviceId } ?: return false
    return match.consumeType in setOf("", "bath") &&
        (match.roomId.isBlank() || match.roomId == info.roomId) &&
        (match.floorId.isBlank() || match.floorId == info.floorId) &&
        (match.buildingId.isBlank() || match.buildingId == info.buildingId)
}

internal suspend fun WhxinnaWalletAccess.quote(
    login: WalletLogin.Connected, reference: BathReference,
): BathQuote {
    val info = lookupWaterDevice(login, reference)
    val device = describe(info)
    fun blocked(problem: BathProblem) = BathQuote(BathPreview(device, block = problem))
    // A project name is a display label. The authenticated lookup above is scoped
    // by requestProject, which also rejects contradictory IDs before parsing.
    if (!info.projectConfirmed && waterCall(login) { currentSession()?.projectInfo?.projectId.isNullOrBlank() }) {
        return blocked(BathProblem.PROJECT)
    }
    if (info.consumeType.isNotBlank() && info.consumeType != "bath") return blocked(BathProblem.UNSUPPORTED)
    val network = info.waterNetwork() ?: return blocked(BathProblem.UNSUPPORTED)
    if (!info.readyForWater()) return blocked(BathProblem.UNAVAILABLE)

    val rule = waterCall(login) {
        getDeviceChargeRule(device.id, checkNotNull(currentSession()).userInfo.staffGroupId)
    }
    // A project with only a project ID and its own HTTPS endpoint must
    // independently confirm the exact device in the tariff response.
    if (!info.projectConfirmed && !rule.echoedDeviceId) return blocked(BathProblem.PROJECT)
    if (rule.deviceId != device.id) return blocked(BathProblem.PRICE)
    if (rule.consumeType.isNotBlank() && rule.consumeType != "bath") return blocked(BathProblem.UNSUPPORTED)
    if (info.consumeType.isBlank() && !(rule.consumeType == "bath" && rule.echoedDeviceId) &&
        !listedAsBath(login, info)) {
        return blocked(BathProblem.UNSUPPORTED)
    }
    val unit = when (rule.billingUnit) {
        "元/升", "元/L" -> "升"
        "元/分钟", "元/分" -> "分钟"
        "元/秒" -> "秒"
        "元/吨" -> "吨"
        "元/次" -> "次"
        else -> return blocked(BathProblem.PRICE)
    }
    if (rule.unitPriceFen <= 0 || rule.preDeductFen < 0 ||
        rule.minBalanceFen < 0) return blocked(BathProblem.PRICE)

    val methods = waterCall(login) { queryPayMethods(device.id, "bath") }
    val method = methods.singleOrNull { it.effectivePayChannel == "balance" }
        ?.takeIf { it.enabled && it.cardNo.isBlank() && it.consumeMode == 0 }
        ?: return blocked(BathProblem.PAYMENT)
    val terms = BathTerms(rule.unitPriceFen, unit, rule.preDeductFen, rule.minBalanceFen, method.balanceFen)
    val block = if (terms.balanceFen < maxOf(terms.minimumFen, terms.preDeductFen, 1)) {
        BathProblem.INSUFFICIENT
    } else if (waterCall(login) { queryPendingOrders() }.isNotEmpty()) {
        BathProblem.PENDING_PAY
    } else null
    return BathQuote(BathPreview(device, terms, block), network, rule.id)
}
