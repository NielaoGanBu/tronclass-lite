package top.nyqking.tronclasslite.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** 只存进程内代次，不存任何账号数据。切换边界与短写入互斥，网络、读取和 flush 均在锁外。 */
internal class SessionEpoch {
    private val epoch = MutableStateFlow(0L)
    val changes = epoch.asStateFlow()

    @Synchronized
    fun capture(): Long = epoch.value

    @Synchronized
    fun advance(clear: () -> Unit = {}) {
        epoch.value++
        clear()
    }

    fun requireCurrent(ticket: Long) {
        if (ticket != capture()) throw CancellationException("会话已切换")
    }

    suspend fun write(ticket: Long, action: () -> Unit) {
        val context = currentCoroutineContext()
        synchronized(this) {
            context.ensureActive()
            requireCurrent(ticket)
            action()
        }
    }

    /** 在切换线程前取票，排队期间切换了账号的请求不再执行。 */
    suspend fun <T> io(block: suspend (Long) -> T): T {
        val ticket = capture()
        return withContext(Dispatchers.IO) {
            requireCurrent(ticket)
            try {
                block(ticket)
            } finally {
                // 旧请求的错误（包括 401）同样不能影响新账号。
                requireCurrent(ticket)
            }
        }
    }
}
