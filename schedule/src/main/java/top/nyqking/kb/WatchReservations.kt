package top.nyqking.kb

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 先落盘再交给发送方。只存散列和布尔值，不保存请求、凭据或课表。 */
internal class WatchReservations(ctx: Context, private val demo: Boolean) : WatchLedger, AdditionLedger {
    private val prefs = ctx.applicationContext.getSharedPreferences(
        if (demo) "selection_watch_demo_claims" else "selection_watch_claims", Context.MODE_PRIVATE,
    )

    // KTX edit 不返回 commit 的布尔结果；落盘失败必须阻止发送。
    @SuppressLint("ApplySharedPref", "UseKtx")
    override suspend fun claim(owner: WatchIdentity, target: WatchTarget) = withContext(Dispatchers.IO) {
        val prefix = "${owner.scope.key}/${owner.round}/"
        val keys = listOf("course/${target.kchId}", "section/${target.jxbId}").map {
            MessageDigest.getInstance("SHA-256").digest((prefix + it).toByteArray()).toHexString()
        }
        synchronized(lock) {
            if (keys.any(prefs::contains)) return@synchronized false
            prefs.edit().putBoolean(keys.first(), true).putBoolean(keys.last(), true).commit()
        }
    }

    fun resetDemo() {
        check(BuildConfig.DEBUG && demo)
        synchronized(lock) { prefs.edit { clear() } }
    }

    private fun key(scope: SelectionScope, label: String) = MessageDigest.getInstance("SHA-256")
        .digest(("${scope.key}/1/" + label).toByteArray()).toHexString()

    override fun problem(scope: SelectionScope, target: WatchTarget): WatchBlock? {
        check(!demo)
        return when {
            prefs.contains(key(scope, "pending")) -> WatchBlock.PENDING
            prefs.contains(key(scope, "course/${target.kchId}")) ||
                prefs.contains(key(scope, "section/${target.jxbId}")) -> WatchBlock.DUPLICATE
            else -> null
        }
    }

    /** 一次同步事务同时锁定本学期、课程和班级。仅核实完整已选后释放学期锁。 */
    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun reserve(scope: SelectionScope, target: WatchTarget) = synchronized(lock) {
        problem(scope, target)?.let { throw WatchFailure(it) }
        if (!prefs.edit().putBoolean(key(scope, "course/${target.kchId}"), true)
                .putBoolean(key(scope, "section/${target.jxbId}"), true)
                .putString(key(scope, "pending"), key(scope, "section/${target.jxbId}")).commit())
            throw WatchFailure(WatchBlock.PENDING)
    }

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun verified(scope: SelectionScope, target: WatchTarget) = synchronized(lock) {
        check(!demo)
        val pending = key(scope, "pending")
        check(prefs.getString(pending, null) == key(scope, "section/${target.jxbId}"))
        if (!prefs.edit().remove(pending).commit()) throw WatchFailure(WatchBlock.PENDING)
    }

    private companion object { val lock = Any() }
}
