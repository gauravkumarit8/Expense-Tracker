package com.autoexpensetracker.util

import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction

/** How much recent spending is sitting in "Other", and which merchants it is. Pure Kotlin. */
data class OtherSummary(val otherSpend: Double, val totalSpend: Double, val otherCount: Int)

/** One merchant whose payments are all in Other, with the id of a stand-in transaction to edit. */
data class OtherMerchant(val key: String, val displayName: String, val total: Double, val count: Int, val representativeId: Long)

object OtherSpend {
    const val WINDOW_DAYS = 90
    const val MIN_COUNT = 5
    const val MIN_AMOUNT = 500.0
    const val MIN_SHARE = 0.25

    private const val DAY_MS = 86_400_000L

    private fun isOther(tx: Transaction): Boolean = (tx.category ?: "OTHER") == "OTHER"

    private fun recentSent(transactions: List<Transaction>, nowMillis: Long): List<Transaction> {
        val since = nowMillis - WINDOW_DAYS * DAY_MS
        return transactions.filter { it.direction == Direction.SENT && it.timestampMillis in since..nowMillis }
    }

    fun summary(transactions: List<Transaction>, nowMillis: Long): OtherSummary {
        val sent = recentSent(transactions, nowMillis)
        var total = 0.0
        var other = 0.0
        var count = 0
        for (t in sent) {
            total += t.amount
            if (isOther(t)) { other += t.amount; count++ }
        }
        return OtherSummary(other, total, count)
    }

    /**
     * Worth asking the user to sort it out: enough payments, enough money, and a
     * real share of everything they spent. Below that, "Other" is just noise.
     */
    fun shouldNudge(s: OtherSummary): Boolean =
        s.otherCount >= MIN_COUNT && s.otherSpend >= MIN_AMOUNT && s.totalSpend > 0.0 && s.otherSpend >= MIN_SHARE * s.totalSpend

    /**
     * The biggest merchants (by amount) whose payments are in Other, grouped by the same
     * whole-name key the category rules use. Payments with no usable merchant name cannot be
     * grouped, so they are left out.
     */
    fun topMerchants(transactions: List<Transaction>, nowMillis: Long, n: Int): List<OtherMerchant> {
        val groups = LinkedHashMap<String, MutableList<Transaction>>()
        for (t in recentSent(transactions, nowMillis)) {
            if (!isOther(t)) continue
            val key = CategoryRules.keyFor(t.merchantOrContact) ?: continue
            groups.getOrPut(key) { ArrayList() }.add(t)
        }
        val out = ArrayList<OtherMerchant>()
        for ((key, list) in groups) {
            var total = 0.0
            for (t in list) total += t.amount
            var latest = list[0]
            for (t in list) if (t.timestampMillis > latest.timestampMillis) latest = t
            // The spelling used most often is what the user will recognise.
            val name = list.groupBy { it.merchantOrContact.orEmpty().trim() }.entries
                .sortedByDescending { it.value.size }.first().key
            out.add(OtherMerchant(key, if (name.isEmpty()) key else name, total, list.size, latest.id))
        }
        return out.sortedByDescending { it.total }.take(n)
    }
}
