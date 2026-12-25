package top.nyqking.tronclasslite.data

import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 畅课会话过期后的后台续登。同时失败的请求只续一次；学校明确要求重新输密码后，
 * 同一登录代次内不再反复尝试。网络问题照常抛出，不能当成登出。
 */
internal class SchoolRenewal(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val lock = Mutex()
    private var deniedEpoch: Long? = null
    private var retryAt: Long? = null

    /** 发请求前取一次；失败时用它判断别的请求是否已经续好了。 */
    @Volatile
    var mark = 0L
        private set

    suspend fun renew(after: Long, epoch: Long, work: suspend () -> Boolean): Boolean = lock.withLock {
        if (mark != after) return@withLock true
        if (deniedEpoch == epoch) return@withLock false
        val renewed = try {
            // 点名每几秒轮询一次，认证站连不上时不能跟着反复重试。
            if (retryAt?.let { now() < it } == true) throw ApiException("暂时连不上学校认证服务，请稍后再试")
            work()
        } catch (_: SessionExpiredException) {
            false
        } catch (e: IOException) {
            retryAt = now() + 10_000
            throw e
        }
        retryAt = null
        if (renewed) mark++ else deniedEpoch = epoch
        renewed
    }
}
