package top.nyqking.kb

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.net.toUri
import java.text.Normalizer
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** 与住理的边界只有启动应用/打开应用商店。没有第三方登录、支付订单或支付结果回调。 */
internal object ZhuliApp {
    const val PACKAGE = "com.whxinna.userplatform"
    const val KMP_PACKAGE = "com.whxinna.app"
    const val KMP_RELEASES = "https://github.com/KazemiyaMione/whxinna-kmp/releases"
    const val DOWNLOAD = "https://sj.qq.com/appdetail/com.whxinna.userplatform"

    enum class Install { READY, NOT_INSTALLED, UNAVAILABLE }

    private fun launchIntent(pm: PackageManager, target: String = PACKAGE): Intent? {
        val launch = pm.getLaunchIntentForPackage(target) ?: return null
        val component = launch.component?.takeIf { it.packageName == target } ?: return null
        // 只启动包管理器返回的桌面组件，不转送参数、金额、认证信息或任意 URI。
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(target).setComponent(component)
    }

    fun installation(context: Context, target: String = PACKAGE): Install {
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            val info = pm.getApplicationInfo(target, 0)
            if (info.enabled && launchIntent(pm, target) != null) Install.READY else Install.UNAVAILABLE
        } catch (_: PackageManager.NameNotFoundException) {
            Install.NOT_INSTALLED
        } catch (_: SecurityException) {
            Install.UNAVAILABLE
        }
    }

    // Keep the assistant below the external activity so system Back returns to the same card.
    fun openKmp(activity: android.app.Activity, state: Install): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val intent = when (state) {
            Install.READY -> runCatching { launchIntent(activity.packageManager, KMP_PACKAGE) }
                .getOrNull() ?: return false
            Install.NOT_INSTALLED -> Intent(Intent.ACTION_VIEW, KMP_RELEASES.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
            Install.UNAVAILABLE -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$KMP_PACKAGE".toUri())
        }
        return start(activity, intent)
    }

    fun open(context: Context, state: Install): Boolean {
        val intent = when (state) {
            Install.READY -> runCatching { launchIntent(context.packageManager) }.getOrNull()
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED) ?: return false
            Install.NOT_INSTALLED -> Intent(Intent.ACTION_VIEW, "market://details?id=$PACKAGE".toUri())
            Install.UNAVAILABLE -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$PACKAGE".toUri())
        }
        return start(context, intent) || (state == Install.NOT_INSTALLED && download(context))
    }

    fun download(context: Context): Boolean =
        start(context, Intent(Intent.ACTION_VIEW, DOWNLOAD.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))

    private fun start(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal enum class WalletKind(val label: String) { BALANCE("余额"), TOP_UP("充值"), SPEND("消费") }
internal enum class WalletSource(val label: String) { MANUAL("手动记录"), SCREENSHOT("截图核对") }

internal data class WalletEntry(
    val kind: WalletKind,
    val cents: Long,
    val recordedAt: Long,
    val source: WalletSource,
) {
    init {
        require(recordedAt > 0 && cents in 0..9_999_999_999L)
        require(kind == WalletKind.BALANCE || (cents > 0 && source == WalletSource.MANUAL))
    }
}

/** 本机核对记录。充值或消费不推算钱包余额，也不能充当厂商支付凭证。 */
internal object ZhuliWallet {
    const val LIMIT = 60
    private val amount = Regex("""(?:0|[1-9][0-9]{0,7})(?:\.[0-9]{1,2})?""")
    private val title = Regex("""^(?:账户总余额|账户余额|帐户余额|钱包余额|我的余额|可用余额|余额)(?:\(元\))?[:：]?(.*)$""")

    fun cents(text: String): Long? {
        val value = text.trim().takeIf(amount::matches) ?: return null
        return value.substringBefore('.').toLong() * 100L + value.substringAfter('.', "").padEnd(2, '0').toLong()
    }

    fun money(cents: Long) = String.format(Locale.ROOT, "%d.%02d", cents / 100, cents % 100)

    /** 只接受明确余额标签同行或紧接下一行的单一金额。赠送金、优惠券和交易金额不参与合计。 */
    fun candidate(lines: List<String>): Long? {
        val clean = lines.take(160).map {
            Normalizer.normalize(it.take(160), Normalizer.Form.NFKC)
                .trim().replace(Regex("""(?<!\d)\s+|\s+(?!\d)"""), "")
        }.filter(String::isNotBlank)
        val candidates = mutableSetOf<Long>()
        clean.forEachIndexed { index, line ->
            val field = title.matchEntire(line)?.groupValues?.get(1) ?: return@forEachIndexed
            val value = field.ifEmpty { clean.getOrNull(index + 1).orEmpty() }
            if (!value.startsWith('¥') && !value.endsWith('元') && '.' !in value) return@forEachIndexed
            val parsed = cents(value.removePrefix("¥").removeSuffix("元")) ?: return@forEachIndexed
            candidates += parsed
        }
        return candidates.singleOrNull()
    }

    fun add(entries: List<WalletEntry>, entry: WalletEntry): List<WalletEntry> {
        val all = listOf(entry) + entries
        val latestBalance = all.firstOrNull { it.kind == WalletKind.BALANCE }
        val recent = all.take(LIMIT)
        return if (latestBalance != null && latestBalance !in recent) recent.dropLast(1) + latestBalance else recent
    }

    fun monthTotal(entries: List<WalletEntry>, kind: WalletKind, month: YearMonth, zone: ZoneId): Long =
        entries.filter { it.kind == kind && YearMonth.from(Instant.ofEpochMilli(it.recordedAt).atZone(zone)) == month }
            .sumOf(WalletEntry::cents)

    fun encode(entries: List<WalletEntry>) = entries.take(LIMIT).joinToString("\n") {
        listOf(it.kind.name, it.cents, it.recordedAt, it.source.name).joinToString("|")
    }

    fun decode(value: String?): List<WalletEntry> = value?.takeIf { it.length <= 8192 }?.lineSequence()
        ?.take(LIMIT)?.mapNotNull { line ->
            runCatching {
                val values = line.split('|')
                require(values.size == 4)
                WalletEntry(
                    WalletKind.valueOf(values[0]), values[1].toLong(), values[2].toLong(), WalletSource.valueOf(values[3]),
                )
            }.getOrNull()
        }?.toList().orEmpty()

    private fun prefs(context: Context) = context.getSharedPreferences("zhuli_local", Context.MODE_PRIVATE)

    fun read(context: Context, profile: String?): List<WalletEntry> {
        if (profile.isNullOrBlank()) return emptyList()
        val data = prefs(context).all
        return if (profile == data["owner"]) decode(data["entries"] as? String) else emptyList()
    }

    fun write(context: Context, profile: String, entries: List<WalletEntry>) {
        require(profile.isNotBlank())
        prefs(context).edit {
            clear()
            if (entries.isNotEmpty()) {
                putString("owner", profile)
                putString("entries", encode(entries))
            }
        }
    }

    fun clear(context: Context) = prefs(context).edit { clear() }
}
