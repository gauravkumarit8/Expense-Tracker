package com.autoexpensetracker.util

import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction

/**
 * Refunds and reversals. A refund is a received row tagged "refund" (set by the parser, or by
 * hand). [net] is for TOTALS only: a refund that can be matched to an earlier payment reduces
 * that payment and is not counted as money received. Lists keep showing the rows as they are.
 */
object Refunds {
    const val TAG = "refund"
    private const val WINDOW_MILLIS = 60L * 24 * 60 * 60 * 1000
    private val WORDS = Regex("\\b(?:refund|refunded|reversal|reversed)\\b", RegexOption.IGNORE_CASE)
    // "will be refunded" promises money later; it is not the refund itself.
    private val PROMISE = Regex(
        "\\b(?:will|shall|would)\\s+be\\s+(?:\\w+\\s+){0,2}?(?:refund|refunded|reversal|reversed)\\b",
        RegexOption.IGNORE_CASE
    )

    fun looksLikeRefund(text: String): Boolean = WORDS.containsMatchIn(PROMISE.replace(text, " "))

    fun isRefund(t: Transaction): Boolean =
        t.direction == Direction.RECEIVED &&
            (t.tags ?: "").split(",").any { it.trim().equals(TAG, ignoreCase = true) }

    fun net(transactions: List<Transaction>): List<Transaction> {
        val refunds = transactions.filter { isRefund(it) }.sortedBy { it.timestampMillis }
        if (refunds.isEmpty()) return transactions
        val rows = ArrayList<Transaction?>(transactions)
        for (refund in refunds) {
            val at = originalOf(refund, rows)
            if (at < 0) continue
            val original = rows[at]!!
            rows[at] = original.copy(amount = maxOf(0.0, original.amount - refund.amount))
            val self = rows.indexOfFirst { it === refund }
            if (self >= 0) rows[self] = null
        }
        return rows.filterNotNull()
    }

    /** Index of the payment this refund reverses, or -1 when there is no safe answer. */
    private fun originalOf(refund: Transaction, rows: List<Transaction?>): Int {
        val merchant = refund.merchantOrContact?.trim() ?: ""
        var best = -1
        var bestExact = false
        var unnamedMatches = 0
        for (i in rows.indices) {
            val t = rows[i] ?: continue
            if (t.direction != Direction.SENT || t.amount < refund.amount - 0.005) continue
            val age = refund.timestampMillis - t.timestampMillis
            if (age < 0 || age > WINDOW_MILLIS) continue
            val other = t.merchantOrContact?.trim() ?: ""
            val exact = Math.abs(t.amount - refund.amount) < 0.005
            if (merchant.isEmpty() || other.isEmpty()) {
                // Without a name only an equal amount counts, and only if there is just one.
                if (!exact) continue
                unnamedMatches++
            } else if (!sameMerchant(merchant, other)) {
                continue
            }
            val better = best < 0 || (exact && !bestExact) ||
                (exact == bestExact && t.timestampMillis > rows[best]!!.timestampMillis)
            if (better) { best = i; bestExact = exact }
        }
        return if (unnamedMatches > 1) -1 else best
    }

    private fun sameMerchant(a: String, b: String): Boolean =
        a.equals(b, ignoreCase = true) ||
            (minOf(a.length, b.length) >= 4 && (a.startsWith(b, ignoreCase = true) || b.startsWith(a, ignoreCase = true)))
}
