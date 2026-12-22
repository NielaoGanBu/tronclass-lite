package top.nyqking.tronclasslite.ui

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.QrRollcallParser
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.wallet.BathReference

internal sealed interface ScanCode {
    class Attendance(val qr: QrRollcallPayload) : ScanCode
    class Bath(val reference: BathReference) : ScanCode
    class Web(val url: String) : ScanCode
    class Plain(val raw: String) : ScanCode
}

private val webScheme = Regex("(?i)^https?://")
private val explicitScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal fun classifyScan(raw: String): ScanCode {
    val text = raw.trim()
    val web = webScheme.find(text)
    // 旧解析器兼容无协议的 /j?p= 链接。不能从 intent: 等协议的参数里截取签到码。
    val normalized = web?.let { it.value.lowercase() + text.drop(it.value.length) } ?: text
    if (web != null || !explicitScheme.containsMatchIn(text)) {
        QrRollcallParser.parse(normalized)?.let { return ScanCode.Attendance(it) }
    }
    // 共用相机只接受厂商七位屏幕码。裸编号、MAC 和宽松的 id 字段只供住理专用入口使用。
    BathReference.display(raw)?.let { return ScanCode.Bath(it) }
    if (web != null && raw.none(Char::isISOControl) && '\\' !in text) {
        val uri = runCatching { URI(normalized) }.getOrNull()
        val authority = uri?.rawAuthority
        if (!authority.isNullOrBlank() && '@' !in authority && '%' !in authority && !authority.endsWith(':')) {
            val url = normalized.toHttpUrlOrNull()
            if (url != null && url.host.isNotBlank()) return ScanCode.Web(url.toString())
        }
    }
    return ScanCode.Plain(raw)
}

/** 一次扫描只接受一帧。触摸、离开前台、解绑或重新取景后，旧分析回调全部失效。 */
internal class ScanFrames {
    @Volatile private var ticket: Any? = null
    private var live = false
    private var touching = false
    fun resume() {
        live = true
        if (!touching) ticket = Any()
    }
    fun pause() {
        live = false
        ticket = null
    }
    fun touch(down: Boolean) {
        touching = down
        ticket = if (live && !down) Any() else null
    }
    fun capture() = ticket
    // 触摸事件、生命周期和 ML Kit 结果均在主线程交付。
    fun accept(frame: Any?): Boolean {
        if (frame == null || frame !== ticket) return false
        pause()
        return true
    }
}

/** 由 AppState 的主线程作用域持有。离开相机只取消等待，不能重发一个已经提交的请求。 */
internal class ScanActions(
    private val scope: CoroutineScope,
    private val session: () -> Long,
    private val answer: suspend (QrRollcallPayload) -> AnswerOutcome,
    private val refresh: () -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var epoch = session()
    private val submitted = mutableSetOf<Long>()
    private val pending = mutableMapOf<Long, Deferred<AnswerOutcome>>()
    private val failures = mutableMapOf<Long, Pair<Long, AnswerOutcome>>()
    private var lastWeb: Pair<String, Long>? = null

    private fun checkSession(): Long {
        val current = session()
        if (current != epoch) {
            submitted.clear()
            pending.clear()
            failures.clear()
            lastWeb = null
            epoch = current
        }
        return current
    }

    suspend fun sign(qr: QrRollcallPayload, alreadySigned: Boolean): AnswerOutcome {
        val token = checkSession()
        val id = qr.rollcallId
        if (alreadySigned || id in submitted) return AnswerOutcome(true, "本次点名已签到")
        pending[id]?.let { return it.await() }
        failures[id]?.let { (time, outcome) -> if (now() - time < 5_000L) return outcome }
        val request = scope.async(start = CoroutineStart.LAZY) {
            try {
                if (token != session()) throw CancellationException()
                val outcome = try {
                    answer(qr)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionExpiredException) {
                    if (token != session()) throw CancellationException()
                    throw e
                } catch (_: Exception) {
                    AnswerOutcome(false, "未能确认签到结果，请先在签到页核对记录")
                }
                if (token != session()) throw CancellationException()
                if (outcome.ok) {
                    failures.remove(id)
                    submitted.add(id)
                    refresh()
                } else failures[id] = now() to outcome
                outcome
            } finally {
                if (epoch == token) pending.remove(id)
            }
        }
        pending[id] = request
        return request.await()
    }

    fun open(code: ScanCode.Web, launch: (String) -> Unit): String {
        checkSession()
        val url = code.url
        val previous = lastWeb
        if (previous != null && previous.first == url && now() - previous.second < 5_000L) return "已打开过此网址"
        lastWeb = url to now()
        return try {
            launch(url)
            "已在浏览器打开"
        } catch (_: Exception) {
            lastWeb = null
            "无法打开浏览器，请复制网址"
        }
    }
}
