package com.whxinna.kmp.network

import com.whxinna.kmp.model.WhxinnaSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private fun JsonObject.valueOf(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

/** Unknown list shapes and malformed rows must never authorize the next order. */
internal fun orderRows(data: JsonElement, listName: String = "orders"): List<JsonObject> {
    val rows = when (data) {
        is JsonArray -> data
        is JsonObject -> {
            val lists = listOfNotNull(data["rows"], data["list"], data[listName])
            if (lists.isEmpty()) listOf(data) else {
                check(listOf("id", "order_id", "bill_id").none(data::containsKey))
                val result = lists.single() as JsonArray
                for (key in listOf("total", "count")) {
                    if (data.containsKey(key)) check(data.valueOf(key)?.toIntOrNull() == result.size)
                }
                result
            }
        }
        else -> error("未能核对用水订单")
    }
    return rows.map { row ->
        val obj = row as JsonObject
        check(listOf("order_id", "id", "bill_id").any { !obj.valueOf(it).isNullOrBlank() })
        obj
    }
}

/** Reject contradictions even if one identifier would otherwise match the current session. */
internal fun JsonElement.checkBathScope(session: WhxinnaSession) {
    when (this) {
        is JsonArray -> forEach { it.checkBathScope(session) }
        is JsonObject -> {
            fun matches(field: String, expected: String) {
                if (containsKey(field)) check(expected.isNotBlank() && valueOf(field) == expected)
            }
            matches("project_id", session.projectInfo.projectId)
            matches("pid", session.projectInfo.serverAppid)
            matches("appid", session.projectInfo.serverId)
            matches("server_appid", session.projectInfo.serverAppid)
            matches("server_id", session.projectInfo.serverId)
            matches("user_id", session.userInfo.id)
            matches("staff_id", session.userInfo.effectiveStaffId)
            if ("order_id" in this || "bill_id" in this) {
                if ("order_id" in this && "bill_id" in this) check(valueOf("order_id") == valueOf("bill_id"))
                if ("order_status" in this && "status" in this) check(valueOf("status") == valueOf("order_status"))
                if ("pay_channel" in this && "pay_channel_name" in this) {
                    val numericBalance = valueOf("pay_channel") in setOf("1", "balance")
                    check(numericBalance == (valueOf("pay_channel_name") == "balance"))
                }
            }
            for (name in listOf("rows", "list", "devices", "orders", "records", "methods", "pay_methods")) {
                get(name)?.checkBathScope(session)
            }
        }
        else -> Unit
    }
}

// A current device quote cannot inherit an unverified balance from the login summary.
internal fun JsonObject.bathBalance(): Int? {
    fun JsonObject.validPaymentFlags(): Boolean =
        ("enabled" !in this || valueOf("enabled") in setOf("true", "1")) &&
        ("is_hidden" !in this || valueOf("is_hidden") in setOf("false", "0")) &&
        valueOf("card_no").isNullOrBlank()
    if (!validPaymentFlags() || valueOf("consume_mode") != "0") return null
    if ("pay_channel_name" in this && valueOf("pay_channel_name") != "balance") return null
    if ("pay_channel" in this && valueOf("pay_channel") !in setOf("1", "balance")) return null
    val ext = this["extensions"] as? JsonObject
    if ("extensions" in this && (ext == null || !ext.validPaymentFlags())) return null
    val balances = listOfNotNull(this, ext)
        .filter { "balance_fen" in it || "balance" in it || "money" in it }
        .map { it.explicitFen("balance_fen", "balance", "money") ?: return null }
    return balances.distinct().singleOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
}

// ChargeRuleInfo fields are integral fen. Never round a fractional, negative or missing value.
internal fun JsonObject.ruleFen(vararg keys: String): Int {
    val amounts = keys.filter(::containsKey).map {
        valueOf(it)?.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return -1
    }
    return amounts.distinct().singleOrNull() ?: -1
}

/** A receipt must report an exact amount. A missing fee cannot fall back to a deposit or estimate. */
internal fun JsonObject.explicitFen(vararg keys: String): Long? {
    val amounts = keys.filter(::containsKey).map { key ->
        val text = valueOf(key) ?: return null
        if (!text.matches(Regex("[0-9]{1,12}(?:[.][0-9]{1,6})?"))) return null
        val amount = text.toBigDecimal().movePointRight(if (key.endsWith("_fen")) 0 else 2)
        try { amount.longValueExact() } catch (_: ArithmeticException) { return null }
    }
    return amounts.distinct().singleOrNull()
}
