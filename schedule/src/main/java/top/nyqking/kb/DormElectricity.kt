package top.nyqking.kb

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 只有四个标量可以离开解析器。金额与电量分开存，不计算单价或推算缺失项。 */
internal data class DormReadings(
    val lightMoney: String?,
    val lightPower: String?,
    val acMoney: String?,
    val acPower: String?,
) {
    val empty get() = lightMoney == null && lightPower == null && acMoney == null && acPower == null
}

internal data class DormSnapshot(val values: DormReadings, val checkedAt: Long)

internal enum class DormProblem {
    SIGN_IN, ACCOUNT_MISMATCH, NO_READINGS, INVALID_RESPONSE, UNREACHABLE, VERIFY_STUDENT,
    DEVICE_CERTIFICATE, RELAY_UNREACHABLE, RELAY_TLS, RELAY_TRUST, RELAY_TIMEOUT, RELAY_NO_IDENTITY, SCHOOL_TLS, INVALID_NETWORK,
    PAIRING_REQUIRED, RATE_LIMITED, ENROLL_FAILED, ENROLL_TLS, ENROLL_NETWORK, ENROLL_TIMEOUT, DEVICE_KEY,
    PENDING_APPROVAL, APPROVAL_TIMEOUT,
}

internal sealed interface DormResult {
    data class Updated(val snapshot: DormSnapshot) : DormResult
    data class Failed(val problem: DormProblem) : DormResult
}

internal object DormElectricity {
    private val decimal = Regex("""[-+]?[0-9]{1,12}(?:\.[0-9]{1,8})?""")
    private val studentNumber = Regex("[A-Za-z0-9_-]{1,40}")

    /** 来源只允许是教务核实的学号，profile 是宿主的账号隔离标识，不参与接口请求或学号比较。 */
    fun owner(profile: String?, student: String?): String? {
        if (profile.isNullOrBlank() || student == null || !studentNumber.matches(student)) return null
        val bytes = "usst/dorm/v1|$profile|$student".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }

    // 缓存使用独立的白名单格式。即使接口以后新增字段，学校返回的个人资料也无法被序列化。
    fun encode(snapshot: DormSnapshot): String = with(snapshot.values) {
        listOf(snapshot.checkedAt.toString(), lightMoney, lightPower, acMoney, acPower)
            .joinToString("|") { it.orEmpty() }
    }

    fun decode(encoded: String?): DormSnapshot? {
        val fields = encoded?.takeIf { it.length <= 128 }?.split('|') ?: return null
        if (fields.size != 5 || fields.drop(1).any { it.isNotEmpty() && !decimal.matches(it) }) return null
        val at = fields.first().toLongOrNull()?.takeIf { it > 0 } ?: return null
        fun part(index: Int) = fields[index].ifEmpty { null }
        val values = DormReadings(part(1), part(2), part(3), part(4))
        return if (values.empty) null else DormSnapshot(values, at)
    }

    private inline fun JsonReader.fields(visit: (String) -> Unit) {
        val names = hashSetOf<String>()
        beginObject()
        while (hasNext()) {
            val key = nextName()
            require(names.add(key))
            visit(key)
        }
        endObject()
    }

    private fun JsonReader.scalar(): String? = when (peek()) {
        JsonToken.NUMBER, JsonToken.STRING -> nextString()
        else -> { skipValue(); null }
    }

    private fun JsonReader.statusCode(): String? {
        if (peek() != JsonToken.NUMBER) return scalar()
        val code = nextString().toBigDecimalOrNull() ?: return null
        return when {
            code.compareTo(200.toBigDecimal()) == 0 -> "200"
            code.compareTo(999.toBigDecimal()) == 0 -> "999"
            else -> null
        }
    }

    private fun JsonReader.reading(unit: String): String? {
        val text = scalar()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return text.removeSuffix(unit).trimEnd().takeIf { decimal.matches(it) }
    }

    /** 严格检查文档结束、字段类型、业务码和学号。异常文本可能含响应片段，绝不向外传递。 */
    fun parse(response: UsstPortal.Response, student: String, now: () -> Long): DormResult {
        if (!studentNumber.matches(student)) return DormResult.Failed(DormProblem.VERIFY_STUDENT)
        if (response.status != 200 ||
            !response.contentType?.substringBefore(';')?.trim().equals("application/json", ignoreCase = true)
        ) return DormResult.Failed(DormProblem.INVALID_RESPONSE)
        var success = false
        var status: String? = null
        var id: String? = null
        var lightMoney: String? = null
        var lightPower: String? = null
        var acMoney: String? = null
        var acPower: String? = null
        try {
            JsonReader(StringReader(response.body)).use { reader ->
                reader.strictness = Strictness.STRICT
                reader.fields { name ->
                    when (name) {
                        "Success" -> if (reader.peek() == JsonToken.BOOLEAN) success = reader.nextBoolean() else reader.skipValue()
                        "Status" -> status = reader.statusCode()
                        "Data" -> if (reader.peek() != JsonToken.BEGIN_OBJECT) reader.skipValue() else reader.fields { field ->
                            when (field) {
                                "StudentId" -> id = reader.scalar()
                                "SurplusZMMoney" -> lightMoney = reader.reading("元")
                                "SurplusZM" -> lightPower = reader.reading("度")
                                "SurplusKTMoney" -> acMoney = reader.reading("元")
                                "SurplusKT" -> acPower = reader.reading("度")
                                else -> reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                require(reader.peek() == JsonToken.END_DOCUMENT)
            }
        } catch (_: Exception) {
            return DormResult.Failed(DormProblem.INVALID_RESPONSE)
        }
        val values = DormReadings(lightMoney, lightPower, acMoney, acPower)
        return when {
            status == "999" -> DormResult.Failed(DormProblem.SIGN_IN)
            !success || status != "200" || id.isNullOrBlank() -> DormResult.Failed(DormProblem.INVALID_RESPONSE)
            id != student -> DormResult.Failed(DormProblem.ACCOUNT_MISMATCH)
            values.empty -> DormResult.Failed(DormProblem.NO_READINGS)
            else -> DormResult.Updated(DormSnapshot(values, now()))
        }
    }

    /** 手动查询才发请求。先用本站会话，过期时只尝试一次校方 SSO，再交还给可见认证页。 */
    suspend fun query(
        portal: UsstPortal,
        student: String,
        afterWebLogin: Boolean,
        dormCallback: String? = null,
        now: () -> Long = System::currentTimeMillis,
    ): DormResult {
        if (!studentNumber.matches(student)) return DormResult.Failed(DormProblem.VERIFY_STUDENT)
        val signIn = DormResult.Failed(DormProblem.SIGN_IN)
        fun fetch() = try {
            parse(portal.dormFees(), student, now)
        } catch (_: UsstPortal.SignInRequired) {
            signIn
        }
        return try {
            if (afterWebLogin) {
                portal.flushCookies()
                if (dormCallback != null) portal.finishDormLogin(dormCallback)
            }
            var result = fetch()
            if (result == signIn && !afterWebLogin) {
                val reachedCas = portal.resumeDorm()
                result = fetch()
                if (result == signIn && !reachedCas && portal.tryDormCas()) result = fetch()
            } else if (result == signIn) {
                // WebView 的 onPageFinished 可能早于 Cookie 写入，只补一次只读校验。
                delay(450)
                result = fetch()
            }
            // Leave domain/path, SameSite, session and expiry semantics to WebView. No second
            // cookie store, forced expiry extension, ticket persistence or password replay.
            if (result is DormResult.Updated || result == DormResult.Failed(DormProblem.NO_READINGS)) {
                portal.flushCookies()
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (_: UsstPortal.SignInRequired) {
            signIn
        } catch (e: DormAccessFailure) {
            DormResult.Failed(e.problem)
        } catch (_: javax.net.ssl.SSLException) {
            DormResult.Failed(DormProblem.SCHOOL_TLS)
        } catch (e: UsstPortal.HttpFailure) {
            DormResult.Failed(if (e.status == 429) DormProblem.RATE_LIMITED else DormProblem.INVALID_RESPONSE)
        } catch (_: Exception) {
            DormResult.Failed(DormProblem.UNREACHABLE)
        }
    }
}
