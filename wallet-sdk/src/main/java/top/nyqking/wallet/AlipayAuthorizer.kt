/*
 * Alipay AuthTask result handling adapted from KazemiyaMione/whxinna-kmp @ 03050abd (MIT).
 * See assets/whxinna-kmp-LICENSE.txt.
 */
package top.nyqking.wallet

import android.app.Activity
import com.alipay.sdk.app.AuthTask
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class AlipayAuthorization(
    val success: Boolean,
    val authCode: String = "",
    val memo: String = "",
)

fun interface AuthorizationLauncher {
    suspend fun authorize(activity: Activity, authInfo: String): AlipayAuthorization
}

/** Native Alipay app authorization. The returned temporary auth_code is exchanged by the API. */
object AlipayAuthorizer : AuthorizationLauncher {
    override suspend fun authorize(activity: Activity, authInfo: String): AlipayAuthorization =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = AuthTask(activity).auth(authInfo, true).orEmpty()
                val status = Regex("resultStatus=\"?\\{?([0-9]+)\\}?\"?").find(raw)?.groupValues?.get(1).orEmpty()
                val memo = Regex("memo=\"?\\{?([^}\"]*)\\}?\"?").find(raw)?.groupValues?.get(1).orEmpty()
                if (status != "9000") {
                    return@runCatching AlipayAuthorization(
                        success = false,
                        memo = when (status) {
                            "6001" -> "已取消授权"
                            "4000" -> "授权失败"
                            "" -> if (raw.isBlank()) "支付宝未返回结果" else "授权失败"
                            else -> memo.ifBlank { "授权失败($status)" }
                        },
                    )
                }
                val body = Regex("result=\"?\\{([^}]*)\\}?\"?").find(raw)?.groupValues?.get(1)
                    ?: runCatching {
                        val json = Json { ignoreUnknownKeys = true; isLenient = true }
                        json.parseToJsonElement(raw).jsonObject["result"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull() ?: raw
                val decoded = runCatching { URLDecoder.decode(body, "UTF-8") }.getOrDefault(body)
                val code = Regex("""auth_code=([^&}]+)""").find(decoded)?.groupValues?.get(1).orEmpty()
                AlipayAuthorization(
                    success = code.isNotBlank(),
                    authCode = code,
                    memo = if (code.isBlank()) "登录信息获取失败" else "",
                )
            }.getOrElse { AlipayAuthorization(false, memo = "支付宝授权失败") }
        }
}
