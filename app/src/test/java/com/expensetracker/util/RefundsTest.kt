package com.autoexpensetracker.util

import com.autoexpensetracker.Checks
import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction
import org.junit.Test

class RefundsTest {
    private val checks = Checks()
    private val day = 24L * 60 * 60 * 1000

    private fun paid(amount: Double, who: String?, onDay: Int) = Transaction(
        amount = amount, direction = Direction.SENT, merchantOrContact = who,
        bankOrSource = "BANK", timestampMillis = onDay * day, rawTextHash = "p$amount$who$onDay"
    )

    private fun back(amount: Double, who: String?, onDay: Int, tags: String? = "refund") = Transaction(
        amount = amount, direction = Direction.RECEIVED, merchantOrContact = who,
        bankOrSource = "BANK", timestampMillis = onDay * day, tags = tags, rawTextHash = "r$amount$who$onDay"
    )

    private fun amounts(list: List<Transaction>): List<Double> = Refunds.net(list).map { it.amount }

    @Test
    fun allChecks() {
        checks.check("full refund", amounts(listOf(paid(500.0, "Amazon", 1), back(500.0, "AMAZON", 5))) == listOf(0.0))
        checks.check("part refund", amounts(listOf(paid(500.0, "Amazon", 1), back(200.0, "Amazon Pay", 5))) == listOf(300.0))
        checks.check("untagged is income", amounts(listOf(paid(500.0, "Amazon", 1), back(500.0, "Amazon", 5, null))).size == 2)
        checks.check("tag among others", amounts(listOf(paid(50.0, "Uber", 1), back(50.0, "Uber", 2, "work, Refund"))) == listOf(0.0))
        checks.check("other merchant", amounts(listOf(paid(500.0, "Flipkart", 1), back(500.0, "Amazon", 5))).size == 2)
        checks.check("refund before payment", amounts(listOf(paid(500.0, "Amazon", 9), back(500.0, "Amazon", 5))).size == 2)
        checks.check("too old", amounts(listOf(paid(500.0, "Amazon", 1), back(500.0, "Amazon", 70))).size == 2)
        checks.check("bigger than payment", amounts(listOf(paid(100.0, "Amazon", 1), back(500.0, "Amazon", 5))).size == 2)
        checks.check("exact amount preferred", amounts(listOf(paid(200.0, "Amazon", 1), paid(900.0, "Amazon", 3), back(200.0, "Amazon", 5))) == listOf(0.0, 900.0))
        checks.check("unnamed single", amounts(listOf(paid(99.0, null, 1), back(99.0, null, 2))) == listOf(0.0))
        checks.check("unnamed ambiguous", amounts(listOf(paid(99.0, null, 1), paid(99.0, "Shop", 1), back(99.0, null, 2))).size == 3)
        checks.check("two refunds one payment", amounts(listOf(paid(500.0, "Amazon", 1), back(300.0, "Amazon", 2), back(300.0, "Amazon", 3))) == listOf(200.0, 300.0))

        checks.check("refund wording", Refunds.looksLikeRefund("Refund of Rs 200 credited to a/c"))
        checks.check("reversal wording", Refunds.looksLikeRefund("UPI txn reversed. Rs 50 credited"))
        checks.check("promise is not a refund", !Refunds.looksLikeRefund("If failed, it will be reversed in 3 days"))
        checks.check("ordinary credit", !Refunds.looksLikeRefund("Rs 500 credited to your account"))
        checks.assertAll()
    }
}
