package top.nyqking.tronclasslite.data

import java.security.MessageDigest
import kotlin.math.abs

internal const val ToneCount = 12
private const val DefaultCacheSize = 240

// 色相（OKLCH h°）与中性标记，仅供防撞算法使用
private val ToneHue = intArrayOf(86, 58, 152, 196, 232, 262, 284, 306, 330, 356, 255, 50)
private val ToneNeutral = booleanArrayOf(false, false, false, false, false, false, false, false, false, false, true, true)

private fun courseHash(id: Long): Long {
    var z = id
    z = (z xor (z ushr 33)) * 0xff51afd7ed558ccdUL.toLong()
    z = (z xor (z ushr 33)) * 0xc4ceb9fe1a85ec53UL.toLong()
    return z xor (z ushr 33)
}

internal fun preferredTone(id: Long) = java.lang.Long.remainderUnsigned(courseHash(id), ToneCount.toLong()).toInt()
internal fun courseMotif(id: Long) = java.lang.Long.remainderUnsigned(courseHash(id) ushr 16, 4L).toInt()

private fun hueGap(a: Int, b: Int): Int = when {
    a == b -> 0
    ToneNeutral[a] && ToneNeutral[b] -> 0
    ToneNeutral[a] || ToneNeutral[b] -> 180
    else -> abs(ToneHue[a] - ToneHue[b]).let { minOf(it, 360 - it) }
}

/** ids：当前学期课程（API 顺序）；sticky：已持久化的分配。返回合并后的完整表。 */
internal fun assignCourseTones(ids: List<Long>, sticky: Map<Long, Int>): Map<Long, Int> {
    val use = IntArray(ToneCount)
    val out = sticky.filterValues { it in 0 until ToneCount }.toMutableMap()
    ids.forEach { id -> out[id]?.let { use[it]++ } }
    ids.forEachIndexed { i, id ->
        if (id in out) return@forEachIndexed
        val near = (i - 3..i + 3).filter { it != i }.mapNotNull { ids.getOrNull(it)?.let(out::get) }
        val least = use.min()
        val pref = preferredTone(id)
        val candidates = (0 until ToneCount).map { (pref + it * 5) % ToneCount }.filter { use[it] == least }
        fun gap(s: Int) = near.minOfOrNull { hueGap(s, it) } ?: 180
        val slot = candidates.firstOrNull { gap(it) >= 40 } ?: candidates.maxBy(::gap)
        out[id] = slot
        use[slot]++
    }
    return out
}

/** 自动色与自选色分开保存。手动选色、重置都不重新分配其他课程。 */
internal data class CourseTones(
    val defaults: Map<Long, Int> = emptyMap(),
    val overrides: Map<Long, Int> = emptyMap(),
) {
    fun slot(id: Long): Int = overrides[id]?.takeIf { it in 0 until ToneCount }
        ?: defaults[id]?.takeIf { it in 0 until ToneCount }
        ?: preferredTone(id)
}

/** 仅在登录校验成功后绑定学校和账号，偏好键不直接记录用户编号。 */
internal class CourseTonePreferences(
    site: String,
    userId: Long,
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private val account = MessageDigest.getInstance("SHA-256")
        .digest("$site|$userId".toByteArray()).toHexString()
    private val defaultsKey = "defaults.$account"
    private val overridesKey = "overrides.$account"

    private fun decode(key: String): Map<Long, Int> = buildMap {
        read(key)?.splitToSequence(';')?.forEach { entry ->
            val id = entry.substringBefore(':', "").toLongOrNull() ?: return@forEach
            val slot = entry.substringAfter(':', "").toIntOrNull() ?: return@forEach
            if (id > 0 && slot in 0 until ToneCount) put(id, slot)
        }
    }

    private fun encode(entries: Collection<Map.Entry<Long, Int>>) =
        entries.joinToString(";") { "${it.key}:${it.value}" }

    fun load() = CourseTones(decode(defaultsKey), decode(overridesKey))

    fun assign(current: CourseTones, ids: List<Long>): CourseTones {
        val defaults = assignCourseTones(ids, current.defaults)
        // 只限制自动色的磁盘缓存，将本学期放在末尾。自选色永不随缓存淘汰。
        val recent = (defaults - ids.toSet()) + ids.associateWith(defaults::getValue)
        val encoded = encode(recent.entries.toList().takeLast(DefaultCacheSize))
        if (encoded != read(defaultsKey)) write(defaultsKey, encoded)
        return current.copy(defaults = recent)
    }

    fun select(current: CourseTones, id: Long, slot: Int?): CourseTones {
        if (id <= 0 || (slot != null && slot !in 0 until ToneCount)) return current
        val next = if (slot == null) current.overrides - id else current.overrides + (id to slot)
        if (next == current.overrides) return current
        write(overridesKey, encode(next.entries))
        return current.copy(overrides = next)
    }
}
