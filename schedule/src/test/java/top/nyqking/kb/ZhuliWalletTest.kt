package top.nyqking.kb

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhuliWalletTest {
    @Test fun moneyIsExactToACentAndMissingIsNeverZero() {
        assertEquals(0L, ZhuliWallet.cents("0.00"))
        assertEquals(102L, ZhuliWallet.cents(" 1.02 "))
        assertEquals(130L, ZhuliWallet.cents("1.3"))
        assertEquals(1234500L, ZhuliWallet.cents("12345"))
        assertEquals("19.80", ZhuliWallet.money(1980))
        for (invalid in listOf("", "null", "NaN", "1.234", "1e4", "-3", "00.3", "00", ".5", "开发者", "100000000")) {
            assertNull(invalid, ZhuliWallet.cents(invalid))
        }
    }

    @Test fun onlyAUniqueExplicitBalanceIsOfferedForReview() {
        assertEquals(1250L, ZhuliWallet.candidate(listOf("住理生活", "账户总余额", "¥12.50", "补贴 4.00 元", "代金券 1 张")))
        assertEquals(5200L, ZhuliWallet.candidate(listOf("钱包余额：￥ 52.00", "已充值 20.00 元")))
        assertEquals(900L, ZhuliWallet.candidate(listOf("账户余额（元）", "9.00")))
        assertEquals(0L, ZhuliWallet.candidate(listOf("余额", "0 元")))
        assertEquals(900L, ZhuliWallet.candidate(listOf("账户余额 9.00", "账户余额 9.00")))
        for (lines in listOf(
            listOf("订单金额", "12.30元"), listOf("补贴余额 3.00元"), listOf("充值 5.00", "消 费 2.10"),
            listOf("余额 3.10", "余额 9.10"), listOf("账户余额", "13800000000"), listOf("钱包余额", "2026-12-20"),
            listOf("余额 3 5.00"), listOf("余额 3.02 元 + 1元"), listOf("余额 -4.00 元"),
            listOf("可用余额", "支付密码"), listOf("余额", "12:33:00"),
        )) assertNull(lines.toString(), ZhuliWallet.candidate(lines))
    }

    @Test fun bookkeepingNeverIncreasesOrDecreasesLastBalance() {
        val balance = WalletEntry(WalletKind.BALANCE, 1820, 1, WalletSource.SCREENSHOT)
        var entries = listOf(balance)
        repeat(80) { i ->
            entries = ZhuliWallet.add(entries, WalletEntry(WalletKind.TOP_UP, 1000, 2L + i, WalletSource.MANUAL))
        }
        assertEquals(ZhuliWallet.LIMIT, entries.size)
        assertEquals(balance, entries.single { it.kind == WalletKind.BALANCE })
        val spend = WalletEntry(WalletKind.SPEND, 520, 100, WalletSource.MANUAL)
        entries = ZhuliWallet.add(entries, spend)
        assertEquals(balance, entries.first { it.kind == WalletKind.BALANCE })
        assertEquals(entries, ZhuliWallet.decode(ZhuliWallet.encode(entries)))
        assertThrows(IllegalArgumentException::class.java) { spend.copy(cents = 0) }
        assertThrows(IllegalArgumentException::class.java) { spend.copy(source = WalletSource.SCREENSHOT) }
        assertThrows(IllegalArgumentException::class.java) { balance.copy(cents = -11) }
    }

    @Test fun monthTotalsUseRecordingDateInTheLocalTimeZone() {
        val cut = Instant.parse("2026-11-30T16:00:00Z").toEpochMilli()
        val entries = listOf(
            WalletEntry(WalletKind.SPEND, 100L, cut - 1, WalletSource.MANUAL),
            WalletEntry(WalletKind.SPEND, 48L, cut, WalletSource.MANUAL),
            WalletEntry(WalletKind.TOP_UP, 1024L, cut, WalletSource.MANUAL),
            WalletEntry(WalletKind.BALANCE, 900L, cut, WalletSource.SCREENSHOT),
        )
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(48L, ZhuliWallet.monthTotal(entries, WalletKind.SPEND, YearMonth.of(2026,12), zone))
        assertEquals(1024L, ZhuliWallet.monthTotal(entries, WalletKind.TOP_UP, YearMonth.of(2026,12), zone))
        assertEquals(100L, ZhuliWallet.monthTotal(entries, WalletKind.SPEND, YearMonth.of(2026,11), zone))
    }

    @Test fun corruptSavedEntriesAreNotRendered() {
        for (line in listOf(
            null, "", "BALANCE|-11|1234|MANUAL", "SPEND|5|1234|SCREENSHOT", "SPEND|4|abc|MANUAL",
            "SPEND|4|1234|UNKNOWN", "BALANCE|0|1234|MANUAL|name",
        )) assertTrue(ZhuliWallet.decode(line).isEmpty())
    }
}
