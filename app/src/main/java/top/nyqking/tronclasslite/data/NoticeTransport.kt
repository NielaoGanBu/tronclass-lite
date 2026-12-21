package top.nyqking.tronclasslite.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer

internal interface NoticeTransport {
    suspend fun feed(): NoticeFeed
    suspend fun test(code: String): AppNotice
    fun changes(): Flow<Long>
}

/** 独立的匿名连接，无学校登录上下文、Cookie、用户参数或跨站重定向。 */
internal class NoticeHttp(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS).retryOnConnectionFailure(false)
        .build(),
) : NoticeTransport {
    private val stream by lazy {
        client.newBuilder().readTimeout(40, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
    }

    private fun request(path: String, code: String? = null): Request = Request.Builder()
        .url(NoticeCodec.ORIGIN + path)
        .header("Accept", if (path == "events") "text/event-stream" else "application/json")
        .header("Cache-Control", "no-cache, no-store")
        .header("User-Agent", "USST-Notices/1")
        .apply { if (code != null) header("Authorization", "Bearer $code") }
        .get().build()

    private fun Response.checked(expected: String): ResponseBody {
        val reply = body
        if (code != 200 || reply == null || reply.contentType()?.let { it.type + "/" + it.subtype } != expected) {
            throw IOException("消息服务未返回有效内容")
        }
        return reply
    }

    private suspend fun <T> read(request: Request, parse: (String) -> T): T = suspendCancellableCoroutine { wait ->
        val call = client.newCall(request)
        wait.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                wait.resumeWithException(IOException("无法连接消息服务"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val body = it.checked("application/json")
                        require(body.contentLength() <= NoticeCodec.MAX_BYTES)
                        val input = body.source()
                        val buf = Buffer()
                        while (input.read(buf, 8192) != -1L) {
                            require(buf.size <= NoticeCodec.MAX_BYTES)
                        }
                        parse(buf.readUtf8())
                    }
                }
                result.fold(wait::resume) { wait.resumeWithException(IOException("通知格式或状态有误")) }
            }
        })
    }

    override suspend fun feed() = read(request("feed"), NoticeCodec::feed)

    override suspend fun test(code: String): AppNotice {
        require(NoticeCodec.codePattern.matches(code))
        return read(request("test", code), NoticeCodec::trial)
    }

    /** SSE 只传递版本号。正文必须经过相同的快照校验和去重。离开前台时直接取消连接。 */
    override fun changes(): Flow<Long> = callbackFlow {
        val connection = stream.newCall(request("events"))
        connection.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close() }
            override fun onResponse(call: Call, response: Response) {
                runCatching {
                    response.use {
                        val input = it.checked("text/event-stream").source()
                        var feedEvent = false
                        while (!call.isCanceled() && !input.exhausted()) {
                            val line = input.readUtf8LineStrict(2048)
                            when {
                                line == "event: feed" -> feedEvent = true
                                line.isBlank() -> feedEvent = false
                                feedEvent && line.startsWith("data:") -> {
                                    val version = line.removePrefix("data:").trim().toLongOrNull()
                                    if (version != null && version in 0..NoticeCodec.MAX_ID) trySend(version)
                                }
                            }
                        }
                    }
                }
                close()
            }
        })
        awaitClose { connection.cancel() }
    }.conflate()
}
