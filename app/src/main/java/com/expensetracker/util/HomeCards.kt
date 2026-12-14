package com.autoexpensetracker.util

import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction
import java.util.Calendar
import java.util.TimeZone

/** A salary the user entered by hand: the amount and the day it arrived. */
data class SalaryOverride(val amount: Double, val dateMillis: Long)

/** Which optional Home cards are hidden, and the user's own salary, if they set one. */
data class HomeCardSettings(
    val paceHidden: Boolean = false,
    val salaryHidden: Boolean = false,
    val otherHidden: Boolean = false,
    val salaryOverride: SalaryOverride? = null
)

/** The Home cards a user can hide. */
enum class HomeCardKind(val label: String) {
    PACE("Month pace"),
    SALARY("Salary tracker"),
    OTHER("Sort your Other spending")
}

fun HomeCardSettings.isHidden(kind: HomeCardKind): Boolean = when (kind) {
    HomeCardKind.PACE -> paceHidden
    HomeCardKind.SALARY -> salaryHidden
    HomeCardKind.OTHER -> otherHidden
}

fun HomeCardSettings.withHidden(kind: HomeCardKind, hidden: Boolean): HomeCardSettings = when (kind) {
    HomeCardKind.PACE -> copy(paceHidden = hidden)
    HomeCardKind.SALARY -> copy(salaryHidden = hidden)
    HomeCardKind.OTHER -> copy(otherHidden = hidden)
}

/**
 * Rules for the dismissible Home cards and the editable salary card. Pure Kotlin so they can be
 * tested without Android; HomeCardStore keeps the result on the phone.
 */
object HomeCards {

    /** Marks a [SinceLastSalary] built from the user's own entry rather than detected. */
    const val CUSTOM = -1

    const val MAX_SALARY_AGE_DAYS = 400
    private const val DAY_MS = 86_400_000L

    // ---------- storage format: pace=1;salary=0;other=0;sal=35000.0@1761900000000 ----------

    fun encode(s: HomeCardSettings): String {
        val parts = ArrayList<String>()
        parts.add("pace=" + (if (s.paceHidden) "1" else "0"))
        parts.add("salary=" + (if (s.salaryHidden) "1" else "0"))
        parts.add("other=" + (if (s.otherHidden) "1" else "0"))
        val o = s.salaryOverride
        if (o != null) parts.add("sal=" + o.amount + "@" + o.dateMillis)
        return parts.joinToString(";")
    }

    /** Anything unreadable falls back to the defaults (every card shown, no custom salary). */
    fun decode(stored: String?): HomeCardSettings {
        if (stored == null) return HomeCardSettings()
        var pace = false
        var salary = false
        var other = false
        var custom: SalaryOverride? = null
        for (part in stored.split(";")) {
            val kv = part.split("=", limit = 2)
            if (kv.size != 2) continue
            when (kv[0].trim()) {
                "pace" -> pace = kv[1].trim() == "1"
                "salary" -> salary = kv[1].trim() == "1"
                "other" -> other = kv[1].trim() == "1"
                "sal" -> {
                    val at = kv[1].split("@")
                    val amount = at.getOrNull(0)?.toDoubleOrNull()
                    val millis = at.getOrNull(1)?.toLongOrNull()
                    if (amount != null && millis != null && amount > 0.0 && !amount.isNaN() && !amount.isInfinite()) {
                        custom = SalaryOverride(amount, millis)
                    }
                }
            }
        }
        return HomeCardSettings(pace, salary, other, custom)
    }

    // ---------- salary ----------

    /**
     * What the salary card should show: the user's own entry when there is one, otherwise the
     * detected salary (which may be null, and then no card is shown). With an entry, spending
     * is counted from the day the user gave, so a custom salary works even for someone whose
     * history is too short for automatic detection.
     */
    fun resolveSalary(
        detected: SinceLastSalary?,
        custom: SalaryOverride?,
        transactions: List<Transaction>,
        nowMillis: Long
    ): SinceLastSalary? {
        if (custom == null) return detected
        var spent = 0.0
        for (t in transactions) {
            if (t.direction == Direction.SENT && t.timestampMillis >= custom.dateMillis) spent += t.amount
        }
        val days = ((nowMillis - custom.dateMillis) / DAY_MS).toInt().coerceAtLeast(0)
        return SinceLastSalary(custom.amount, custom.dateMillis, CUSTOM, spent, days)
    }

    /** The salary amount typed by the user, or null if it is not a sensible amount. */
    fun parseSalaryAmount(text: String): Double? {
        val v = SearchLogic.parseAmountQuery(text) ?: return null
        return if (v >= 1.0 && v <= 1.0E9) v else null
    }

    /** A salary date is acceptable if it is not in the future and not more than about 13 months back. */
    fun isAcceptableDate(dateMillis: Long, nowMillis: Long): Boolean =
        dateMillis <= nowMillis + DAY_MS && nowMillis - dateMillis <= MAX_SALARY_AGE_DAYS * DAY_MS

    /**
     * The Material date picker reports the chosen day as UTC midnight. Read as a local time that
     * can land on the previous day in a zone behind UTC, so it is turned into noon of the same
     * calendar day, locally.
     */
    fun pickerUtcToLocalNoon(utcMillis: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        utc.timeInMillis = utcMillis
        val local = Calendar.getInstance(tz)
        local.clear()
        local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 12, 0, 0)
        return local.timeInMillis
    }

    /** The reverse, for pre-selecting a stored date in the picker. */
    fun localToPickerUtc(localMillis: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val local = Calendar.getInstance(tz)
        local.timeInMillis = localMillis
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        utc.clear()
        utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        return utc.timeInMillis
    }
}
