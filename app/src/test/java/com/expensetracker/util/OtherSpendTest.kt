package com.autoexpensetracker.util

import com.autoexpensetracker.Checks
import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction
import org.junit.Test

private const val DAY = 86_400_000L
private const val NOW = 1_800_000_000_000L

private fun tx(id: Long, merchant: String?, amount: Double, category: String?, daysAgo: Int = 1, dir: Direction = Direction.SENT) =
    Transaction(rawTextHash = "h$id", id = id, amount = amount, direction = dir, merchantOrContact = merchant,
        bankOrSource = "B", timestampMillis = NOW - daysAgo * DAY, category = category)

class OtherSpendTest {
    private val checks = Checks()
    private fun check(n: String, ok: Boolean) = checks.check(n, ok)

    @Test
    fun summaryAndNudge() {
        val txs = listOf(
            tx(1, "Zed", 1000.0, "OTHER"), tx(2, "Zed", 500.0, null), tx(3, "Quill", 250.0, "OTHER"),
            tx(4, "Rent", 3000.0, "BILLS"), tx(5, "Old", 9999.0, "OTHER", daysAgo = 120),
            tx(6, "Salary", 50000.0, "OTHER", dir = Direction.RECEIVED), tx(7, "Swiggy", 750.0, "FOOD"))
        val s = OtherSpend.summary(txs, NOW)
        check("counts only recent sent Other", s.otherCount == 3)
        check("other spend", s.otherSpend == 1750.0)
        check("total spend ignores old and received", s.totalSpend == 5500.0)
        check("null category counts as Other", OtherSpend.summary(listOf(tx(1, "A", 10.0, null)), NOW).otherCount == 1)
        check("empty", OtherSpend.summary(emptyList(), NOW) == OtherSummary(0.0, 0.0, 0))

        check("nudge when it is a real share", OtherSpend.shouldNudge(OtherSummary(2000.0, 6000.0, 6)))
        check("no nudge with few payments", !OtherSpend.shouldNudge(OtherSummary(2000.0, 6000.0, 4)))
        check("no nudge for tiny amounts", !OtherSpend.shouldNudge(OtherSummary(300.0, 600.0, 9)))
        check("no nudge for a small share", !OtherSpend.shouldNudge(OtherSummary(1000.0, 10000.0, 9)))
        check("no nudge with no spending", !OtherSpend.shouldNudge(OtherSummary(0.0, 0.0, 0)))
        check("exact thresholds nudge", OtherSpend.shouldNudge(OtherSummary(500.0, 2000.0, 5)))
        checks.assertAll()
    }

    @Test
    fun topMerchants() {
        val txs = listOf(
            tx(1, "Zed Mart", 1000.0, "OTHER", daysAgo = 5), tx(2, "ZED MART", 500.0, "OTHER", daysAgo = 2),
            tx(3, "Zed Mart", 200.0, "OTHER", daysAgo = 9), tx(4, "Quill Pens", 900.0, "OTHER"),
            tx(5, "Food Place", 5000.0, "FOOD"), tx(6, null, 4000.0, "OTHER"), tx(7, "UPI 482913", 3000.0, "OTHER"),
            tx(8, "Old Shop", 8000.0, "OTHER", daysAgo = 200), tx(9, "Refund Co", 700.0, "OTHER", dir = Direction.RECEIVED))
        val top = OtherSpend.topMerchants(txs, NOW, 5)
        check("two merchants, biggest first", top.map { it.key } == listOf("zed mart", "quill pens"))
        check("totals add up", top[0].total == 1700.0 && top[1].total == 900.0)
        check("counts", top[0].count == 3 && top[1].count == 1)
        check("most common spelling is the name", top[0].displayName == "Zed Mart")
        check("representative is the latest payment", top[0].representativeId == 2L)
        check("categorised merchants are left out", top.none { it.key == "food place" })
        check("no-name and number-only payments are left out", top.size == 2)
        check("old payments are left out", top.none { it.key == "old shop" })
        check("received money is left out", top.none { it.key == "refund co" })
        check("n limits the list", OtherSpend.topMerchants(txs, NOW, 1).size == 1)
        check("none", OtherSpend.topMerchants(emptyList(), NOW, 5).isEmpty())
        checks.assertAll()
    }
}
