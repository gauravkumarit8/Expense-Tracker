package com.autoexpensetracker.util

import com.autoexpensetracker.Checks
import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Transaction
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

private const val DAY = 86_400_000L

private fun tx(id: Long, amount: Double, dir: Direction, at: Long) =
    Transaction(rawTextHash = "h$id", id = id, amount = amount, direction = dir, merchantOrContact = "M",
        bankOrSource = "B", timestampMillis = at)

class HomeCardsTest {
    private val checks = Checks()
    private fun check(n: String, ok: Boolean) = checks.check(n, ok)

    @Test
    fun storageRoundTrip() {
        check("defaults", HomeCards.decode(null) == HomeCardSettings())
        check("empty string", HomeCards.decode("") == HomeCardSettings())
        check("garbage", HomeCards.decode("nonsense;;=;x=y") == HomeCardSettings())
        val all = HomeCardSettings(true, true, true, SalaryOverride(35000.0, 1_761_900_000_000L))
        check("round trip everything", HomeCards.decode(HomeCards.encode(all)) == all)
        val some = HomeCardSettings(paceHidden = true)
        check("round trip one flag", HomeCards.decode(HomeCards.encode(some)) == some)
        check("flags are independent", HomeCards.decode(HomeCards.encode(HomeCardSettings(salaryHidden = true))).let { !it.paceHidden && it.salaryHidden && !it.otherHidden })
        check("no salary stays none", HomeCards.decode(HomeCards.encode(HomeCardSettings())).salaryOverride == null)
        check("bad salary amount ignored", HomeCards.decode("pace=0;sal=-5@100").salaryOverride == null)
        check("zero salary ignored", HomeCards.decode("sal=0@100").salaryOverride == null)
        check("NaN salary ignored", HomeCards.decode("sal=NaN@100").salaryOverride == null)
        check("missing date ignored", HomeCards.decode("sal=500").salaryOverride == null)
        check("fractional amount survives", HomeCards.decode(HomeCards.encode(HomeCardSettings(salaryOverride = SalaryOverride(1234.5, 99L)))).salaryOverride == SalaryOverride(1234.5, 99L))
        checks.assertAll()
    }

    @Test
    fun hidingAndShowingByKind() {
        var s = HomeCardSettings()
        for (k in HomeCardKind.values()) check("${k.name} starts visible", !s.isHidden(k))
        s = s.withHidden(HomeCardKind.PACE, true)
        check("pace hidden", s.isHidden(HomeCardKind.PACE))
        check("others untouched", !s.isHidden(HomeCardKind.SALARY) && !s.isHidden(HomeCardKind.OTHER))
        s = s.withHidden(HomeCardKind.SALARY, true).withHidden(HomeCardKind.OTHER, true)
        check("all hidden", HomeCardKind.values().all { s.isHidden(it) })
        s = s.withHidden(HomeCardKind.PACE, false)
        check("brought back", !s.isHidden(HomeCardKind.PACE) && s.isHidden(HomeCardKind.SALARY))
        val withSalary = HomeCardSettings(salaryOverride = SalaryOverride(100.0, 5L)).withHidden(HomeCardKind.SALARY, true)
        check("hiding keeps the custom salary", withSalary.salaryOverride == SalaryOverride(100.0, 5L))
        check("each kind has a label", HomeCardKind.values().all { it.label.isNotBlank() })
        checks.assertAll()
    }

    @Test
    fun resolvingTheSalaryCard() {
        val now = 1_800_000_000_000L
        val detected = SinceLastSalary(40000.0, now - 10 * DAY, 3, 12000.0, 10)
        val txs = listOf(
            tx(1, 500.0, Direction.SENT, now - 12 * DAY), tx(2, 700.0, Direction.SENT, now - 8 * DAY),
            tx(3, 300.0, Direction.SENT, now - 2 * DAY), tx(4, 99999.0, Direction.RECEIVED, now - 3 * DAY))
        check("no custom salary: detected as is", HomeCards.resolveSalary(detected, null, txs, now) == detected)
        check("no custom salary and nothing detected", HomeCards.resolveSalary(null, null, txs, now) == null)
        val mine = SalaryOverride(50000.0, now - 9 * DAY)
        val r = HomeCards.resolveSalary(detected, mine, txs, now)!!
        check("custom amount used", r.amount == 50000.0)
        check("custom date used", r.timestampMillis == now - 9 * DAY)
        check("spending counted from the custom date only", r.spentSince == 1000.0)
        check("received money is not spending", r.spentSince < 99999.0)
        check("days since the custom date", r.daysSince == 9)
        check("marked as custom", r.confirmedOccurrences == HomeCards.CUSTOM)
        check("custom works with nothing detected", HomeCards.resolveSalary(null, mine, txs, now) != null)
        check("a date today gives zero days", HomeCards.resolveSalary(null, SalaryOverride(1.0, now), txs, now)!!.daysSince == 0)
        check("a date a moment in the future never gives negative days", HomeCards.resolveSalary(null, SalaryOverride(1.0, now + 1000), txs, now)!!.daysSince == 0)
        check("spending after the salary day counts", HomeCards.resolveSalary(null, SalaryOverride(1.0, now - 2 * DAY), txs, now)!!.spentSince == 300.0)
        checks.assertAll()
    }

    @Test
    fun enteringASalary() {
        check("plain", HomeCards.parseSalaryAmount("35000") == 35000.0)
        check("rupee sign and commas", HomeCards.parseSalaryAmount("₹1,50,000") == 150000.0)
        check("decimal", HomeCards.parseSalaryAmount("42500.50") == 42500.5)
        check("padding", HomeCards.parseSalaryAmount("  35000  ") == 35000.0)
        check("empty", HomeCards.parseSalaryAmount("") == null)
        check("text", HomeCards.parseSalaryAmount("abc") == null)
        check("negative", HomeCards.parseSalaryAmount("-500") == null)
        check("zero", HomeCards.parseSalaryAmount("0") == null)
        check("malformed grouping", HomeCards.parseSalaryAmount("1,2,3") == null)
        check("absurdly large", HomeCards.parseSalaryAmount("99999999999") == null)
        check("a rupee", HomeCards.parseSalaryAmount("1") == 1.0)

        val now = 1_800_000_000_000L
        check("today is fine", HomeCards.isAcceptableDate(now, now))
        check("last month is fine", HomeCards.isAcceptableDate(now - 30 * DAY, now))
        check("two days ahead is not", !HomeCards.isAcceptableDate(now + 2 * DAY, now))
        check("later today is tolerated", HomeCards.isAcceptableDate(now + DAY / 2, now))
        check("399 days back is fine", HomeCards.isAcceptableDate(now - 399 * DAY, now))
        check("older than that is not", !HomeCards.isAcceptableDate(now - 401 * DAY, now))
        checks.assertAll()
    }

    @Test
    fun pickerDatesLandOnTheDayChosen() {
        // The picker returns UTC midnight of the chosen day. Read as a local time that is the
        // previous evening in any zone behind UTC, so it is turned into noon of the same day.
        val utcMidnight = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, Calendar.NOVEMBER, 3, 0, 0, 0) }.timeInMillis
        for (zone in listOf("Asia/Kolkata", "America/Los_Angeles", "Pacific/Auckland", "UTC", "Asia/Kathmandu")) {
            val tz = TimeZone.getTimeZone(zone)
            val local = HomeCards.pickerUtcToLocalNoon(utcMidnight, tz)
            val c = Calendar.getInstance(tz).apply { timeInMillis = local }
            check("$zone same calendar day", c.get(Calendar.YEAR) == 2026 && c.get(Calendar.MONTH) == Calendar.NOVEMBER && c.get(Calendar.DAY_OF_MONTH) == 3)
            check("$zone midday", c.get(Calendar.HOUR_OF_DAY) == 12)
            check("$zone round trip", HomeCards.localToPickerUtc(local, tz) == utcMidnight)
        }
        checks.assertAll()
    }
}
