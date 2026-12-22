package com.whxinna.kmp.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class WhxinnaSession(
    @SerialName("platform_token") val platformToken: String = "",
    @SerialName("user_info") val userInfo: UserInfo = UserInfo(),
    @SerialName("project_info") val projectInfo: ProjectInfo = ProjectInfo()
) {
    val isLoggedIn: Boolean
        get() = platformToken.isNotBlank()

    val hasProject: Boolean
        get() = projectInfo.effectiveServerAddr.isNotBlank()
}

@Serializable
data class UserInfo(
    @SerialName("id") val id: String = "",
    @SerialName("phone") val phone: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("nickname") val nickname: String = "",
    @SerialName("identity_code") val identityCode: String = "",
    @SerialName("staff_id") val staffId: String = "",
    @SerialName("staff_groupid") val staffGroupId: String = "",
    @SerialName("avatar") val avatar: String = "",
    @SerialName("gender") val gender: Int = 0,
    @SerialName("card_no") val cardNo: String = "",
    @SerialName("alipay_account") val alipayAccount: String = "",
    @SerialName("alipay_account_real_name") val alipayAccountRealName: String = "",
    @SerialName("balance_fen") val balanceFen: Int = 0,
    @SerialName("cash_coupon_count") val cashCouponCount: Int = 0
) {
    val displayName: String
        get() = name.ifBlank { nickname.ifBlank { phone.ifBlank { "用户" } } }

    val effectiveStaffId: String
        get() = staffId.ifBlank { id }
}

@Serializable
data class ProjectInfo(
    @SerialName("server_addr") val serverAddr: String = "",
    @SerialName("address") val address: String = "",
    @SerialName("server_appid") val serverAppid: String = "",
    @SerialName("server_id") val serverId: String = "",
    @SerialName("projectname") val projectName: String = "",
    @SerialName("project_id") val projectId: String = "",
    @SerialName("appsecret") val appSecret: String = "",
    @SerialName("session_secret") val sessionSecret: String = ""
) {
    val effectiveServerAddr: String
        get() = serverAddr.ifBlank { address }.trim().trimEnd('/')

    val effectiveSecretKey: String
        get() = sessionSecret.ifBlank { appSecret }
}

typealias ServerInfo = ProjectInfo

@Serializable
data class ProjectItem(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("address") val address: String = "",
    @SerialName("area_name") val areaName: String = "",
    @SerialName("server_appid") val serverAppid: String = "",
    @SerialName("server_id") val serverId: String = "",
    @SerialName("server_addr") val serverAddr: String = "",
    @SerialName("referral_code") val referralCode: String = "",
    @SerialName("is_hide") val isHide: Int = 0
)

@Serializable
data class BuildingItem(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("building_name") val buildingName: String = "",
    @SerialName("gender_type") val genderType: Int = 0,
    @SerialName("device_count") val deviceCount: Int = 0
) {
    val displayName: String
        get() = name.ifBlank { buildingName.ifBlank { "楼栋 $id" } }
}

@Serializable
data class FloorItem(
    @SerialName("id") val id: String = "",
    @SerialName("building_id") val buildingId: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("floor_name") val floorName: String = "",
    @SerialName("device_count") val deviceCount: Int = 0
) {
    val displayName: String
        get() = name.ifBlank { floorName.ifBlank { "楼层 $id" } }
}

@Serializable
data class RoomItem(
    @SerialName("id") val id: String = "",
    @SerialName("building_id") val buildingId: String = "",
    @SerialName("floor_id") val floorId: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("room_name") val roomName: String = "",
    @SerialName("gender_type") val genderType: Int = 0,
    @SerialName("device_count") val deviceCount: Int = 0
) {
    val displayName: String
        get() = name.ifBlank { roomName.ifBlank { "房间 $id" } }
}

@Serializable
data class DeviceInfo(
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("device_type") val deviceType: Int = 0,
    @SerialName("status") val status: Int = 0,
    @SerialName("consume_status") val consumeStatus: Int = 0,
    @SerialName("appointment_status") val appointmentStatus: Int = 0,
    @SerialName("repair_status") val repairStatus: Int = 0,
    @SerialName("net_type") val netType: Int = 0,
    @SerialName("primary_consume_net_type") val primaryConsumeNetType: Int = 0,
    @SerialName("net_module") val netModule: String = "",
    @SerialName("ble_mac") val bleMac: String = "",
    @SerialName("ble_name") val bleName: String = "",
    @SerialName("building_name") val buildingName: String = "",
    @SerialName("floor_name") val floorName: String = "",
    @SerialName("room_name") val roomName: String = "",
    @SerialName("water_supply_time") val waterSupplyTime: String = "",
    @SerialName("group_id") val groupId: Int = 0,
    @SerialName("consume_type") val consumeType: String = "",
    // UI defaults for missing status or network fields are never evidence for a purchase.
    @kotlinx.serialization.Transient val projectConfirmed: Boolean = false,
    @kotlinx.serialization.Transient val buildingId: String = "",
    @kotlinx.serialization.Transient val floorId: String = "",
    @kotlinx.serialization.Transient val roomId: String = "",
    @kotlinx.serialization.Transient val statusConfirmed: Boolean = false,
    @kotlinx.serialization.Transient val statusMalformed: Boolean = false,
) {
    val isBusy: Boolean get() = consumeStatus == 2
    val isReserved: Boolean get() = appointmentStatus == 2
    val isRepairing: Boolean get() = repairStatus != 0

    val netModules: List<Int>
        get() = netModule
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }

    val preferredConsumeNetType: Int
        get() {
            if (primaryConsumeNetType != 0 && primaryConsumeNetType != 4) return primaryConsumeNetType
            netModules.firstOrNull { it != 4 }?.let { return it }
            if (netType != 0) return netType
            return netModules.firstOrNull() ?: 1
        }

    val isBleDevice: Boolean get() = preferredConsumeNetType == 4
    val isAvailable: Boolean get() = !isBusy && !isReserved && !isRepairing && status != 6

    /** Aligned with `devices.CaYB4bTP.js`: 维护 / 维修 / 离线 / 占用 / 繁忙 / 正常. */
    val statusText: String
        get() = when {
            status == 6 -> "维护"
            repairStatus == 1 -> "维修"
            status == 3 && netType != 4 -> "离线"
            appointmentStatus == 2 -> "占用"
            consumeStatus == 2 -> "繁忙"
            else -> "正常"
        }

    /** Formats `waterSupplyTime` JSON array (e.g. `[{"start_time":"06:00","end_time":"23:30"}]`) into `"06:00 - 23:30"`. */
    val formattedWaterSupplyTime: String
        get() {
            val raw = waterSupplyTime.trim()
            if (raw.isBlank() || raw == "[]") return ""
            if (!raw.startsWith("[")) return raw
            return try {
                val arr = modelJson.parseToJsonElement(raw) as? JsonArray ?: return raw
                val windows = arr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val s = (obj["start_time"] ?: obj["start"])?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim().orEmpty()
                    val e = (obj["end_time"] ?: obj["end"])?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim().orEmpty()
                    if (s.isBlank() && e.isBlank()) null
                    else "${trimTimeSeconds(s)} - ${trimTimeSeconds(e)}"
                }
                if (windows.isEmpty()) "" else windows.joinToString(" / ")
            } catch (_: Exception) {
                raw
            }
        }

    val locationText: String
        get() = listOf(buildingName, floorName, roomName)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
}

@Serializable
data class BoundDevice(
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("device_type") val deviceType: Int = 0,
    @SerialName("ble_mac") val bleMac: String = "",
    @SerialName("ble_name") val bleName: String = "",
    @SerialName("location_text") val locationText: String = "",
    @SerialName("last_used_at") val lastUsedAt: Long = 0L,
    @SerialName("device_info") val deviceInfo: DeviceInfo? = null
)

@Serializable
data class ChargeRuleInfo(
    @SerialName("id") val id: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("rule_name") val ruleName: String = "",
    @SerialName("unit_price_fen") val unitPriceFen: Int = 0,
    @SerialName("pre_deduct_fen") val preDeductFen: Int = 0,
    @SerialName("min_balance_fen") val minBalanceFen: Int = 0,
    @SerialName("billing_unit") val billingUnit: String = "元/升",
    @SerialName("description") val description: String = "",
    @kotlinx.serialization.Transient val consumeType: String = "",
    @kotlinx.serialization.Transient val echoedDeviceId: Boolean = false,
)

@Serializable
data class ProcessLogEntry(
    val time: String = "",
    val status: String = "",
    val detail: String = "",
    val isWarning: Boolean = false
)

/**
 * Consume order record matching real H5 fields (`index.Dsr0DzCE.js` & `index.B8zC7RFC.js`):
 * - `status` string enum: `created`, `consuming`, `finished`, `cancled`, `refund`,
 *   `prepare_pay`, `waiting_pay`, `waiting_start`, `barrel_clean`.
 */
@Serializable
data class ConsumeOrder(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("prepare_id") val prepareId: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("consume_type") val consumeType: String = "bath",
    @SerialName("status") val status: String = "",
    @SerialName("net_type") val netType: Int = 0,
    @SerialName("pay_channel") val payChannel: Int = 0,
    @SerialName("pay_money_fen") val payMoneyFen: Int = 0,
    @SerialName("amount_fen") val amountFen: Int = 0,
    @SerialName("duration_seconds") val durationSeconds: Int = 0,
    @SerialName("create_at") val createAt: String = "",
    @SerialName("create_time") val createTime: String = "",
    @SerialName("end_time") val endTime: String = "",
    @SerialName("process_log") val processLog: String = "",
    @SerialName("ble_start_cmd") val bleStartCmd: String = "",
    // Unlike the legacy display fallback, an absent or invalid fee is not a zero bill.
    @kotlinx.serialization.Transient val reportedPayFen: Long? = null,
    @kotlinx.serialization.Transient val reportedType: String = "",
    @kotlinx.serialization.Transient val reportedChannel: String = "",
    @SerialName("ble_mac") val bleMac: String = "",
    @SerialName("building_name") val buildingName: String = "",
    @SerialName("floor_name") val floorName: String = "",
    @SerialName("room_name") val roomName: String = ""
) {
    val isConsuming: Boolean
        get() = status == "consuming"

    val isTerminal: Boolean
        get() = status == "finished" || status == "cancled" || status == "refund"

    val isPendingPay: Boolean
        get() = status == "prepare_pay" || status == "waiting_pay"

    val effectivePayMoneyFen: Int
        get() = if (payMoneyFen > 0) payMoneyFen else amountFen

    val effectiveCreateAt: String
        get() = createAt.ifBlank { createTime }

    /** Structured `process_log` entries mirroring `index.Dsr0DzCE.js` (`;` entries, `,` key:value pairs). */
    val parsedProcessLogs: List<ProcessLogEntry>
        get() {
            val raw = processLog.trim()
            if (raw.isBlank()) return emptyList()
            return raw.split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { segment ->
                    var time = ""
                    var statusText = ""
                    val details = mutableListOf<String>()
                    var warning = false
                    val parts = segment.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }
                    for (part in parts) {
                        val sepIdx = part.indexOf(':').let { if (it < 0) part.indexOf('：') else it }
                        if (sepIdx > 0) {
                            val k = part.substring(0, sepIdx).trim()
                            val v = part.substring(sepIdx + 1).trim()
                            when {
                                k.contains("时间") && !k.contains("剩余") -> if (time.isBlank()) time = v else details += "$k: $v"
                                k.contains("运行状态") || k.contains("启动状态") || k == "状态" -> statusText = v
                                k.contains("告警") || k.contains("异常") || k.contains("故障") -> {
                                    warning = true
                                    details += "$k: $v"
                                }
                                else -> details += "$k: $v"
                            }
                        } else {
                            if (part.contains("告警") || part.contains("失败") || part.contains("异常")) warning = true
                            details += part
                        }
                    }
                    if (statusText.contains("告警") || statusText.contains("失败") || statusText.contains("异常")) {
                        warning = true
                    }
                    ProcessLogEntry(
                        time = time,
                        status = statusText.ifBlank { if (details.isNotEmpty()) details.removeAt(0) else segment },
                        detail = details.joinToString(" · "),
                        isWarning = warning
                    )
                }
        }
}

@Serializable
data class WalletInfo(
    @SerialName("balance_fen") val balanceFen: Int = 0,
    @SerialName("gift_balance_fen") val giftBalanceFen: Int = 0,
    @SerialName("total_balance_fen") val totalBalanceFen: Int = 0,
    @SerialName("frozen_balance_fen") val frozenBalanceFen: Int = 0,
    @SerialName("cash_coupon_count") val cashCouponCount: Int = 0
) {
    val effectiveTotalFen: Int
        get() = if (totalBalanceFen > 0) totalBalanceFen else balanceFen + giftBalanceFen
}

@Serializable
data class PayMethodItem(
    @SerialName("channel_code") val channelCode: String = "",
    @SerialName("pay_channel") val payChannel: Int = 0,
    @SerialName("name") val name: String = "",
    @SerialName("card_no") val cardNo: String = "",
    @SerialName("balance_fen") val balanceFen: Int = 0,
    @SerialName("consume_mode") val consumeMode: Int = 0,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("description") val description: String = ""
) {
    /** Exact `pay_channel` string expected by H5 `create_order` / `collect_gprs_device_status` (e.g. `"balance"`, `"alipay_withhold"`). */
    val effectivePayChannel: String
        get() = channelCode.ifBlank { if (payChannel > 0) payChannel.toString() else "" }
}

@Serializable
data class WithholdStatusInfo(
    @SerialName("alipay_status") val alipayStatus: Int = 0,
    @SerialName("wechat_status") val wechatStatus: Int = 0,
    @SerialName("branch_card_status") val branchCardStatus: Int = 0,
    @SerialName("unionpay_status") val unionPayStatus: Int = 0,
    @SerialName("wx_payscore_status") val wxPayScoreStatus: Int = 0,
    @SerialName("agreement_no") val agreementNo: String = ""
) {
    val isAlipaySigned: Boolean get() = alipayStatus == 1 || agreementNo.isNotBlank()
    val isWechatSigned: Boolean get() = wechatStatus == 1
    val isBranchCardSigned: Boolean get() = branchCardStatus == 1
    val isUnionPaySigned: Boolean get() = unionPayStatus == 1
    val isWxPayScoreSigned: Boolean get() = wxPayScoreStatus == 1
}

@Serializable
data class AgreementRequestResult(
    @SerialName("sign_url") val signUrl: String = "",
    @SerialName("resp_content") val respContent: String = "",
    @SerialName("order_str") val orderStr: String = "",
    @SerialName("raw_data") val rawData: String = ""
)

@Serializable
data class PendingOrderInfo(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("consume_type") val consumeType: String = "bath",
    @SerialName("pay_money_fen") val payMoneyFen: Int = 0,
    @SerialName("pay_channel") val payChannel: Int = 0,
    @SerialName("create_at") val createAt: String = "",
    @SerialName("status") val status: String = ""
)

@Serializable
data class ContinuePayResult(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("pay_trade_status") val payTradeStatus: String = "",
    @SerialName("pay_qr_str") val payQrStr: String = "",
    @SerialName("raw_data") val rawData: String = ""
) {
    val isPaid: Boolean
        get() = payTradeStatus.equals("TRADE_SUCCESS", ignoreCase = true)
}

@Serializable
data class OauthBindingItem(
    @SerialName("oauth_type") val oauthType: String = "",
    @SerialName("nick_name") val nickName: String = "",
    @SerialName("open_id") val openId: String = "",
    @SerialName("avatar") val avatar: String = "",
    @SerialName("is_bound") val isBound: Boolean = false
)

@Serializable
data class StaffCardItem(
    @SerialName("card_no") val cardNo: String = "",
    @SerialName("card_name") val cardName: String = "",
    @SerialName("category") val category: String = "cloud_card",
    @SerialName("status") val status: Int = 0,
    @SerialName("balance_fen") val balanceFen: Int = 0
) {
    val statusName: String
        get() = when (status) {
            0 -> "正常"
            1 -> "挂失"
            8 -> "冻结"
            else -> "状态 $status"
        }
}

@Serializable
data class UserRelatedDetails(
    @SerialName("alipay_account") val alipayAccount: String = "",
    @SerialName("alipay_account_real_name") val alipayAccountRealName: String = "",
    @SerialName("alipay_user_id") val alipayUserId: String = "",
    @SerialName("balance_fen") val balanceFen: Int = 0,
    @SerialName("cash_coupon_count") val cashCouponCount: Int = 0,
    @SerialName("phone") val phone: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("withhold") val rawWithhold: String = ""
) {
    val hasAlipayAccount: Boolean
        get() = alipayAccount.isNotBlank() || alipayUserId.isNotBlank()
}

@Serializable
data class RechargeQuotaItem(
    @SerialName("id") val id: String = "",
    @SerialName("quota") val quotaYuan: Double = 0.0,
    @SerialName("gift") val giftYuan: Double = 0.0,
    @SerialName("label") val label: String = "",
    @SerialName("is_custom") val isCustom: Boolean = false
)

@Serializable
data class RechargeOrderResult(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("out_trade_no") val outTradeNo: String = "",
    @SerialName("order_content") val orderContent: String = "",
    @SerialName("raw_data") val rawData: String = ""
)

@Serializable
data class RechargeOrderStatus(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("out_trade_no") val outTradeNo: String = "",
    @SerialName("trade_status") val tradeStatus: String = "",
    @SerialName("recharge_value_fen") val rechargeValueFen: Int = 0
) {
    val isPaid: Boolean
        get() = tradeStatus.equals("TRADE_SUCCESS", ignoreCase = true) ||
            tradeStatus.equals("payed", ignoreCase = true)
}

@Serializable
data class BleHandshakeResult(
    @SerialName("cmd") val cmd: String = "",
    @SerialName("session_key") val sessionKey: String = "",
    @SerialName("raw_data") val rawData: String = ""
)

@Serializable
data class BleStartResult(
    @SerialName("order_id") val orderId: String = "",
    @SerialName("cmd") val cmd: String = "",
    @SerialName("accepted") val accepted: Boolean = false,
    @SerialName("raw_data") val rawData: String = ""
)

class WhxinnaApiException(
    val errMsg: String = "",
    override val message: String,
    val httpStatus: Int = 200,
    val requiresLogout: Boolean = false
) : Exception(message)

private val modelJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun trimTimeSeconds(value: String): String {
    val timeOnly = value
        .substringAfter('T')
        .substringAfter(' ')
        .trim()
    val parts = timeOnly.split(':')
    return if (parts.size >= 2) "${parts[0]}:${parts[1]}" else timeOnly
}
