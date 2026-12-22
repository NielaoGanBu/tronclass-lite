package top.nyqking.tronclasslite.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.net.URI

/** 全站的应用通知独立于学校账号，只有匿名公开消息和本人主动取回的短时测试样稿。 */
internal data class AppNotice(
    val id: Long,
    val title: String,
    val body: String,
    val url: String,
    val publishedAtMs: Long,
    val expiresAtMs: Long,
) {
    val trial get() = id < 0
    fun available(now: Long) = now < expiresAtMs
}

internal data class NoticeFeed(val revision: Long, val issuedAt: Long, val items: List<AppNotice>)

internal data class NoticeInbox(
    val subscribed: Boolean = false,
    val alerts: Boolean = false,
    val revision: Long = -1,
    val syncedAt: Long = 0,
    val items: List<AppNotice> = emptyList(),
    val unread: Set<Long> = emptySet(),
    val muted: Set<Long> = emptySet(),
) {
    fun popup(now: Long, after: Long = 0L): AppNotice? = if (!subscribed) null else items.firstOrNull {
        it.id > after && !it.trial && it.id in unread && it.id !in muted && it.available(now)
    }

    fun mute(id: Long) = if (id > 0 && id in unread) copy(muted = muted + id) else this

    fun compact(now: Long): NoticeInbox {
        val active = items.filter { it.available(now) }
        if (active.size == items.size) return this
        val ids = active.mapTo(mutableSetOf()) { it.id }
        return copy(items = active, unread = unread intersect ids, muted = muted intersect ids)
    }

    fun markRead(id: Long) = copy(unread = unread - id)

    /** 完整生效列表内没有的条目即已撤回或到期。首次/重新订阅建立基线，不推送存量。 */
    fun update(snapshot: NoticeFeed, now: Long): NoticeInbox {
        if (!subscribed || snapshot.revision < revision) return compact(now)
        val incoming = snapshot.items.filter { it.available(now) }
        val publicItems = incoming.sortedByDescending { it.id }
        val tests = items.filter { it.trial && it.available(now) }
        val keep = tests + publicItems
        val fresh = if (revision < 0) emptySet() else incoming.filter { it.id > revision }.mapTo(mutableSetOf()) { it.id }
        return copy(
            revision = snapshot.revision, syncedAt = now, items = keep,
            unread = (unread + fresh) intersect keep.map { it.id }.toSet(),
            muted = muted intersect publicItems.map { it.id }.toSet(),
        )
    }

    fun insertTrial(item: AppNotice, now: Long): NoticeInbox {
        require(item.trial && item.available(now))
        if (!subscribed || items.any { it.id == item.id }) return this
        val current = compact(now)
        val keep = listOf(item) + current.items.filterNot { it.trial }
        return current.copy(items = keep, unread = current.unread.intersect(keep.map { it.id }.toSet()) + item.id)
    }
}

internal object NoticeCodec {
    const val MAX_BYTES = 1024L * 1024L
    const val MAX_ITEMS = 50
    const val MAX_ID = 9_007_199_254_740_991L
    const val ORIGIN = "https://blog.nyqking.top/usst-notices/v1/"
    val codePattern = Regex("[0-9a-f]{24}")
    private val allowed = setOf("blog.nyqking.top", "proj.knie.dev", "bksy.usst.edu.cn")
    private val forbidden = Regex("""[\x00-\x09\x0b-\x1f\x7f\u202a-\u202e\u2066-\u2069]""")
    fun allowedLink(link: String): Boolean = runCatching {
        val uri = URI(link).parseServerAuthority()
        link.length <= 512 && uri.scheme == "https" && uri.rawAuthority in allowed && uri.host in allowed &&
            !forbidden.containsMatchIn(link) && !Regex("%(?:00|0a|0d|5c)", RegexOption.IGNORE_CASE).containsMatchIn(link)
    }.getOrDefault(false)

    private fun root(raw: String): JsonObject {
        require(raw.length <= MAX_BYTES)
        val reader = JsonReader(raw.reader()).apply { strictness = Strictness.STRICT }
        val result = JsonParser.parseReader(reader).asJsonObject
        require(reader.peek() == JsonToken.END_DOCUMENT && result.long("version") == 1L)
        return result
    }

    private fun JsonObject.long(key: String): Long = getAsJsonPrimitive(key).let {
        require(it.isNumber)
        it.asString.toLong()
    }

    private fun JsonObject.text(key: String, max: Int, multiline: Boolean = false) =
        getAsJsonPrimitive(key).let {
            require(it.isString)
            it.asString.also { text ->
                require(text.codePointCount(0, text.length) <= max && !forbidden.containsMatchIn(text))
                require(multiline || '\n' !in text)
                require(key == "url" || text.isNotBlank())
            }
        }

    private fun item(element: JsonElement): AppNotice = with(element.asJsonObject) {
        val item = AppNotice(
            long("id"), text("title", 60), text("body", 1800, multiline = true), text("url", 512),
            long("publishedAtMs"), long("expiresAtMs"),
        )
        require(item.id in -MAX_ID..MAX_ID && item.id != 0L)
        require(item.url.isEmpty() || allowedLink(item.url))
        require(item.publishedAtMs in 1..MAX_ID && item.expiresAtMs > item.publishedAtMs &&
            item.expiresAtMs - item.publishedAtMs <= if (item.trial) 600_000L else 30L * 86_400_000)
        item
    }

    fun feed(raw: String): NoticeFeed = with(root(raw)) {
        val revision = long("revision")
        val issued = long("serverTimeMs")
        require(revision in 0..MAX_ID && issued in 1..MAX_ID)
        val rows = getAsJsonArray("items")
        require(rows.size() <= MAX_ITEMS)
        val items = rows.map(::item)
        require(items.distinctBy { it.id }.size == items.size)
        require(items.all { it.id in 1..revision && it.publishedAtMs <= issued && it.available(issued) })
        NoticeFeed(revision, issued, items)
    }

    fun trial(raw: String): AppNotice = with(root(raw)) {
        val issued = long("serverTimeMs")
        item(get("item")).also { require(it.trial && it.publishedAtMs <= issued && it.available(issued)) }
    }

    /** 显式字段名可在混淆后稳定读取；不会保存请求、响应头或测试码。 */
    fun encode(box: NoticeInbox) = JsonObject().apply {
        addProperty("version", 1)
        addProperty("enabled", box.subscribed)
        addProperty("alerts", box.alerts)
        addProperty("revision", box.revision)
        addProperty("synced", box.syncedAt)
        add("items", JsonArray().apply {
            for (entry in box.items) add(JsonObject().apply {
                addProperty("id", entry.id)
                addProperty("title", entry.title)
                addProperty("body", entry.body)
                addProperty("url", entry.url)
                addProperty("publishedAtMs", entry.publishedAtMs)
                addProperty("expiresAtMs", entry.expiresAtMs)
                addProperty("unread", entry.id in box.unread)
                if (entry.id in box.muted) addProperty("muted", true)
            })
        })
    }.toString()

    fun decode(raw: String): NoticeInbox = with(root(raw)) {
        if (!getAsJsonPrimitive("enabled").asBoolean) return NoticeInbox()
        val rows = getAsJsonArray("items")
        require(rows.size() <= MAX_ITEMS + 1)
        val items = rows.map(::item)
        val unread = rows.filter { it.asJsonObject.get("unread").asBoolean }.mapTo(mutableSetOf()) { it.asJsonObject.long("id") }
        val muted = rows.filter { it.asJsonObject.get("muted")?.asBoolean == true }
            .mapTo(mutableSetOf()) { it.asJsonObject.long("id") }
        NoticeInbox(true, getAsJsonPrimitive("alerts").asBoolean, long("revision"), long("synced"), items, unread, muted)
    }
}
