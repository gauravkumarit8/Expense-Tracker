package com.autoexpensetracker.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingFlat
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoexpensetracker.data.BudgetDao
import com.autoexpensetracker.data.Category
import com.autoexpensetracker.util.BudgetPolicy
import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Reminder
import com.autoexpensetracker.data.ReminderDao
import com.autoexpensetracker.data.Transaction
import com.autoexpensetracker.ui.theme.BrandGreen
import com.autoexpensetracker.ui.theme.MutedText
import com.autoexpensetracker.ui.theme.SemanticGray
import com.autoexpensetracker.ui.theme.SemanticRed
import com.autoexpensetracker.util.MonthPace
import com.autoexpensetracker.util.HomeCardKind
import com.autoexpensetracker.util.HomeCardSettings
import com.autoexpensetracker.util.HomeCards
import com.autoexpensetracker.util.OtherSpend
import com.autoexpensetracker.util.MonthRange
import com.autoexpensetracker.util.SalaryDetector
import com.autoexpensetracker.util.SinceLastSalary
import com.autoexpensetracker.util.formatInr
import com.autoexpensetracker.util.formatInrWhole
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.autoexpensetracker.util.Refunds
import androidx.compose.ui.res.stringResource
import com.autoexpensetracker.R

/**
 * Home dashboard — the app's new landing tab (see REQUIREMENTS.md open
 * item: "no dashboard home page"). Deliberately kept in its own file
 * rather than folded into MainActivity.kt, which is already ~2,700 lines
 * (see REQUIREMENTS.md ยง Open Items on the "one giant file" architecture
 * debt) — this at least stops that file from growing further for new
 * screens.
 *
 * Pulls together a glanceable summary rather than duplicating any single
 * tab: this month's net position, the categories closest to (or over)
 * their budget, the soonest-due reminders, and the most recent activity —
 * each section links straight to its full screen via the nav callbacks.
 *
 * Styling deliberately leans on `MaterialTheme.colorScheme` (brand green
 * from ui/theme/, not hardcoded hex) for the hero card and section
 * chrome, per the incremental-migration approach called out in
 * REQUIREMENTS.md re: the ~70 hardcoded-hex-color debt elsewhere in
 * MainActivity.kt — new screens should be theme-driven from the start
 * rather than adding to that pile. `TransactionRow` in the recent-activity
 * list is the one deliberate exception: it's reused as-is (now `internal`
 * instead of `private`) from MainActivity.kt so a transaction looks
 * identical whether seen here or on the Transactions tab.
 */
/** Comparison basis for the "Today's spending" trend card. */
private enum class SpendComparisonPeriod(val label: String) {
    YESTERDAY("vs yesterday"),
    LAST_WEEK("vs last week"),
    LAST_MONTH("vs last month")
}

@Composable
internal fun DashboardScreen(
    budgetDao: BudgetDao,
    reminderDao: ReminderDao,
    allTransactions: List<Transaction>,
    onSeeAllTransactions: () -> Unit,
    onSeeCharts: () -> Unit,
    onSeeBudgets: () -> Unit,
    onSeeReminders: () -> Unit,
    onAddTransaction: () -> Unit,
    notificationAccessGranted: Boolean,
    transactionsLoaded: Boolean,
    onEnableNotificationAccess: () -> Unit,
    onImportHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    showWeeklyInvite: Boolean,
    onWeeklyInviteAccept: () -> Unit,
    onWeeklyInviteDismiss: () -> Unit,
    showCaptureOffWarning: Boolean,
    homeCards: HomeCardSettings,
    onHideCard: (HomeCardKind) -> Unit,
    onEditSalary: (SinceLastSalary?) -> Unit,
    onSortOther: () -> Unit
) {
    val monthRange = remember { MonthRange.current() }
    // Totals use this: matched refunds come off what was spent and are not income.
    val counted = remember(allTransactions) { Refunds.net(allTransactions) }
    val monthTransactions = remember(allTransactions) {
        counted.filter { monthRange.contains(it.timestampMillis) }
    }
    val spent = remember(monthTransactions) {
        monthTransactions.filter { it.direction == Direction.SENT }.sumOf { it.amount }
    }
    val received = remember(monthTransactions) {
        monthTransactions.filter { it.direction == Direction.RECEIVED }.sumOf { it.amount }
    }
    val net = received - spent

    // Today vs a comparable prior day — deliberately a single day-to-day
    // comparison for all three basis options (not "today vs this whole
    // week"), so the number is always answering the same question ("was
    // I up or down on a typical day") regardless of which basis is
    // selected. LAST_MONTH uses Calendar.MONTH - 1 on the same
    // day-of-month, which can land oddly for day 29-31 in a
    // shorter/longer month — an accepted rough edge for a comparison
    // feature, not a precision accounting figure.
    var comparisonPeriod by remember { mutableStateOf(SpendComparisonPeriod.YESTERDAY) }
    fun startOfDay(cal: Calendar): Long = (cal.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    fun totalOnDay(direction: Direction, dayStartMillis: Long): Double {
        val dayEndMillis = dayStartMillis + 24L * 60 * 60 * 1000
        return counted
            .filter { it.direction == direction && it.timestampMillis in dayStartMillis until dayEndMillis }
            .sumOf { it.amount }
    }
    fun spendOnDay(dayStartMillis: Long): Double = totalOnDay(Direction.SENT, dayStartMillis)
    val todaySpend = remember(allTransactions) { spendOnDay(startOfDay(Calendar.getInstance())) }
    // The card used to show only today's SENT figure; received (and so the
    // day's net) was only visible in the monthly hero card above it.
    val todayReceived = remember(allTransactions) {
        totalOnDay(Direction.RECEIVED, startOfDay(Calendar.getInstance()))
    }
    val comparisonSpend = remember(allTransactions, comparisonPeriod) {
        val comparisonCal = Calendar.getInstance().apply {
            when (comparisonPeriod) {
                SpendComparisonPeriod.YESTERDAY -> add(Calendar.DAY_OF_MONTH, -1)
                SpendComparisonPeriod.LAST_WEEK -> add(Calendar.DAY_OF_MONTH, -7)
                SpendComparisonPeriod.LAST_MONTH -> add(Calendar.MONTH, -1)
            }
        }
        spendOnDay(startOfDay(comparisonCal))
    }

    // The salary the user entered by hand wins over the detected one, and makes the card
    // available even before there is enough history to detect a salary.
    val sinceLastSalary = remember(allTransactions, homeCards.salaryOverride) {
        HomeCards.resolveSalary(
            SalaryDetector.detect(counted),
            homeCards.salaryOverride,
            counted,
            System.currentTimeMillis()
        )
    }
    // Recent spending sitting in "Other", and whether it is worth asking the user to sort it.
    val otherSummary = remember(allTransactions) { OtherSpend.summary(counted, System.currentTimeMillis()) }
    val canSortOther = remember(allTransactions) { OtherSpend.topMerchants(counted, System.currentTimeMillis(), 1).isNotEmpty() }

    val budgets by budgetDao.getAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val spendByCategory = remember(monthTransactions) {
        monthTransactions.filter { it.direction == Direction.SENT }
            .groupBy { Category.fromNameOrNull(it.category) ?: Category.OTHER }
            .mapValues { (_, txs) -> txs.sumOf { it.amount } }
    }
    // Categories closest to (or already over) their limit surface first —
    // those are the ones actually worth a glance on the home screen.
    val topBudgets = remember(budgets, spendByCategory) {
        budgets.mapNotNull { b ->
            val cat = Category.fromNameOrNull(b.category) ?: return@mapNotNull null
            if (!BudgetPolicy.isBudgetable(cat)) return@mapNotNull null
            Triple(cat, spendByCategory[cat] ?: 0.0, b.monthlyLimit)
        }.sortedByDescending { (_, spentAmt, limit) -> if (limit > 0) spentAmt / limit else 0.0 }
            .take(3)
    }

    // "How is this month going": projection, comparison with last month and,
    // only if budgets exist, a safe daily amount. Logic lives in MonthPace (tested).
    val monthPaceLines = remember(allTransactions, budgets, spent, spendByCategory) {
        val cal = Calendar.getInstance()
        val prev = (cal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val lastRange = MonthRange(prev.get(Calendar.YEAR), prev.get(Calendar.MONTH))
        val lastSpent = counted
            .filter { it.direction == Direction.SENT && lastRange.contains(it.timestampMillis) }
            .sumOf { it.amount }
        var limitTotal = 0.0
        var budgetSpent = 0.0
        for (b in budgets) {
            val cat = Category.fromNameOrNull(b.category) ?: continue
            if (!BudgetPolicy.isBudgetable(cat) || b.monthlyLimit <= 0) continue
            limitTotal += b.monthlyLimit
            budgetSpent += spendByCategory[cat] ?: 0.0
        }
        MonthPace.lines(
            MonthPace.compute(
                MonthPace.Input(
                    spent = spent,
                    dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
                    daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH),
                    lastMonthSpent = lastSpent,
                    budgetLimit = limitTotal,
                    budgetSpent = budgetSpent
                )
            )
        ) { formatInrWhole(it) }
    }

    val reminders by reminderDao.getAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val upcomingReminders = remember(reminders) {
        val today = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
        reminders.sortedBy { r ->
            val diff = r.dueDayOfMonth - today
            if (diff < 0) diff + 31 else diff
        }.take(3)
    }

    val recentTransactions = remember(allTransactions) {
        allTransactions.sortedByDescending { it.timestampMillis }.take(5)
    }
    val timeFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..20 -> "Good evening"
            else -> "Good night"
        }
    }

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }

    AnimatedVisibility(
        visibleState = visibleState,
        enter = fadeIn(animationSpec = tween(350)) + slideInVertically(animationSpec = tween(350)) { it / 8 }
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Until the first transaction arrives, say what is happening and what to expect.
            if (transactionsLoaded && allTransactions.isEmpty()) {
                item {
                    FirstRunCard(
                        notificationAccessGranted = notificationAccessGranted,
                        onEnableNotificationAccess = onEnableNotificationAccess,
                        onImportHistory = onImportHistory,
                        onAddTransaction = onAddTransaction,
                        onOpenSettings = onOpenSettings
                    )
                }
            }

            // Auto-capture worked before and has stopped: say so, with the fix one tap away.
            if (showCaptureOffWarning) {
                item { CaptureOffCard(onTurnOn = onEnableNotificationAccess) }
            }
            // One-time offer of the weekly summary notification.
            if (showWeeklyInvite) {
                item { WeeklySummaryInviteCard(onTurnOn = onWeeklyInviteAccept, onNotNow = onWeeklyInviteDismiss) }
            }

            item {
                Column {
                    Text("$greeting 👋", style = MaterialTheme.typography.titleMedium, color = MutedText)
                    Text(monthRange.label(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }

            item {
                MonthSummaryHeroCard(spent = spent, received = received, net = net, onClick = onSeeCharts)
            }

            if (monthPaceLines.isNotEmpty() && !homeCards.paceHidden) {
                item { MonthPaceCard(lines = monthPaceLines, onDismiss = { onHideCard(HomeCardKind.PACE) }) }
            }

            if (!homeCards.otherHidden && canSortOther && OtherSpend.shouldNudge(otherSummary)) {
                item {
                    OtherNudgeCard(
                        summary = otherSummary,
                        onSort = onSortOther,
                        onDismiss = { onHideCard(HomeCardKind.OTHER) }
                    )
                }
            }

            item {
                TodaySpendCard(
                    todaySpend = todaySpend,
                    todayReceived = todayReceived,
                    comparisonSpend = comparisonSpend,
                    comparisonPeriod = comparisonPeriod,
                    onComparisonPeriodChange = { comparisonPeriod = it }
                )
            }

            if (sinceLastSalary != null && !homeCards.salaryHidden) {
                item {
                    SincePaydayCard(
                        info = sinceLastSalary,
                        onEdit = { onEditSalary(sinceLastSalary) },
                        onDismiss = { onHideCard(HomeCardKind.SALARY) }
                    )
                }
            }

            item {
                DashboardSection(title = stringResource(R.string.budgets_to_watch), onSeeAll = onSeeBudgets) {
                    if (topBudgets.isEmpty()) {
                        EmptySectionCard(
                            message = stringResource(R.string.no_budgets_set_yet_add),
                            actionLabel = "Set a budget",
                            onAction = onSeeBudgets
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            topBudgets.forEach { (cat, spentAmt, limit) ->
                                BudgetGlanceRow(cat, spentAmt, limit)
                            }
                        }
                    }
                }
            }

            item {
                DashboardSection(title = stringResource(R.string.upcoming_bills), onSeeAll = onSeeReminders) {
                    if (upcomingReminders.isEmpty()) {
                        EmptySectionCard(
                            message = stringResource(R.string.no_reminders_yet_add_bills),
                            actionLabel = "Add a reminder",
                            onAction = onSeeReminders
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            upcomingReminders.forEach { reminder -> UpcomingReminderRow(reminder) }
                        }
                    }
                }
            }

            item {
                DashboardSection(title = stringResource(R.string.recent_activity), onSeeAll = onSeeAllTransactions) {
                    if (recentTransactions.isEmpty()) {
                        EmptySectionCard(
                            message = stringResource(R.string.no_transactions_captured_yet_theyll),
                            actionLabel = "Add manually",
                            onAction = onAddTransaction
                        )
                    } else {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                            Column {
                                recentTransactions.forEach { tx -> TransactionRow(tx, timeFormat, onClick = onSeeAllTransactions) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodaySpendCard(
    todaySpend: Double,
    todayReceived: Double,
    comparisonSpend: Double,
    comparisonPeriod: SpendComparisonPeriod,
    onComparisonPeriodChange: (SpendComparisonPeriod) -> Unit
) {
    // Spending MORE than the comparison day is the "bad" direction here
    // (red, trending up) and spending LESS is "good" (green, trending
    // down) — the reverse of how up/down colors usually work for e.g. a
    // stock price, which is intentional: this is a spend tracker, not an
    // investment tracker, and less spending is the desired direction.
    val (trendIcon, trendColor, trendText) = when {
        comparisonSpend <= 0.0 && todaySpend <= 0.0 -> Triple(Icons.Filled.TrendingFlat, MutedText, "No spending yet")
        comparisonSpend <= 0.0 -> Triple(Icons.Filled.TrendingUp, SemanticRed, "No spend that day to compare")
        else -> {
            val percent = ((todaySpend - comparisonSpend) / comparisonSpend) * 100
            when {
                percent > 0.5 -> Triple(Icons.Filled.TrendingUp, SemanticRed, "+${"%.0f".format(percent)}% ${comparisonPeriod.label}")
                percent < -0.5 -> Triple(Icons.Filled.TrendingDown, MaterialTheme.colorScheme.primary, "${"%.0f".format(percent)}% ${comparisonPeriod.label}")
                else -> Triple(Icons.Filled.TrendingFlat, MutedText, "About the same ${comparisonPeriod.label}")
            }
        }
    }

    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.today), style = MaterialTheme.typography.labelLarge, color = MutedText)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SpendComparisonPeriod.entries.forEach { period ->
                        FilterChip(
                            selected = period == comparisonPeriod,
                            onClick = { onComparisonPeriodChange(period) },
                            label = { Text(period.name.lowercase().replaceFirstChar { it.uppercase() }.replace("_", " "), style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            // Same sign convention as the monthly hero card: net = received - sent.
            val todayNet = todayReceived - todaySpend
            val netColor = when {
                todayNet > 0.0 -> BrandGreen
                todayNet < 0.0 -> SemanticRed
                else -> MutedText
            }
            Text(stringResource(R.string.net), style = MaterialTheme.typography.labelMedium, color = MutedText)
            Text(
                "${if (todayNet >= 0) "+" else "−"}${formatInr(kotlin.math.abs(todayNet))}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = netColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                TodayStat(label = stringResource(R.string.sent), amount = todaySpend, color = SemanticRed)
                TodayStat(label = stringResource(R.string.received), amount = todayReceived, color = BrandGreen)
            }
            Spacer(modifier = Modifier.height(8.dp))
            // The comparison chips and this trend line are about SPENDING
            // (sent), not net — less spending is the "good" direction.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(trendIcon, contentDescription = null, tint = trendColor, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(trendText, style = MaterialTheme.typography.bodySmall, color = trendColor)
            }
        }
    }
}

@Composable
private fun TodayStat(label: String, amount: Double, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MutedText)
        Text(
            formatInr(amount),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Shows what's happened since the last time the detected salary/main
 * income actually arrived (see [SalaryDetector]) — spent so far, days
 * elapsed, and what fraction of that credit is gone. Absent entirely (not
 * an empty state) when no recurring income pattern is confirmed yet, since
 * a wrong guess here would be worse than no card at all — a single
 * dashboard card asserting "your salary was X" based on a shaky pattern
 * match could easily look authoritative to someone glancing at their
 * phone, so this only ever shows once the pattern is genuinely confirmed
 * across 2+ months.
 */
@Composable
private fun SincePaydayCard(info: SinceLastSalary, onEdit: () -> Unit, onDismiss: () -> Unit) {
    val custom = info.confirmedOccurrences == HomeCards.CUSTOM
    val spentFraction = if (info.amount > 0) (info.spentSince / info.amount).toFloat().coerceIn(0f, 1f) else 0f
    val dateFormat = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }

    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 4.dp, bottom = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (custom) "Since your salary" else "Since your last salary credit",
                    style = MaterialTheme.typography.labelLarge,
                    color = MutedText,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit your salary", tint = MutedText)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Hide the salary card", tint = MutedText)
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(formatInr(info.spentSince), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "spent of ${formatInr(info.amount)} received on ${dateFormat.format(Date(info.timestampMillis))}",
                        style = MaterialTheme.typography.bodySmall, color = MutedText
                    )
                }
                Text(
                    "${info.daysSince}d ago",
                    style = MaterialTheme.typography.labelMedium,
                    color = MutedText
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            // MaterialTheme.colorScheme.primary is a @Composable property —
            // it must be read here, in composable scope, NOT inside the
            // Canvas draw lambda below (that lambda runs as DrawScope, not
            // a @Composable context; calling it there fails to compile:
            // "@Composable invocations can only happen from the context of
            // a @Composable function" — this is exactly what broke the CI
            // build; see the decision log).
            val progressColor = MaterialTheme.colorScheme.primary
            val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            Canvas(modifier = Modifier.fillMaxWidth().height(10.dp)) {
                drawRoundRect(color = trackColor, cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f))
                drawRoundRect(
                    color = if (spentFraction >= 1f) SemanticRed else progressColor,
                    size = size.copy(width = size.width * spentFraction),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f)
                )
            }
            if (custom) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    stringResource(R.string.you_entered_this_salary_tap),
                    style = MaterialTheme.typography.labelSmall, color = MutedText,
                    modifier = Modifier.padding(end = 12.dp)
                )
            } else if (info.confirmedOccurrences < 3) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Based on ${info.confirmedOccurrences} months so far — gets more reliable with more history.",
                    style = MaterialTheme.typography.labelSmall, color = MutedText,
                    modifier = Modifier.padding(end = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun MonthSummaryHeroCard(spent: Double, received: Double, net: Double, onClick: () -> Unit) {
    // Green means the month is net positive; a net-negative month is red, so the
    // card never shows a loss on a "good news" background.
    val negative = net < 0
    val gradient = Brush.horizontalGradient(
        if (negative) listOf(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.errorContainer)
        else listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
    )
    val onColor = if (negative) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        onClick = onClick,
        color = Color.Transparent
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(20.dp)
        ) {
            Text(
                stringResource(R.string.this_months_net),
                style = MaterialTheme.typography.labelLarge,
                color = onColor.copy(alpha = 0.85f)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "${if (net >= 0) "+" else "−"}${formatInr(kotlin.math.abs(net))}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = onColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                HeroStat(label = stringResource(R.string.sent), amount = spent, onColor = onColor)
                HeroStat(label = stringResource(R.string.received), amount = received, onColor = onColor)
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, amount: Double, onColor: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = onColor.copy(alpha = 0.85f))
        Text(
            "${formatInr(amount)}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = onColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DashboardSection(title: String, onSeeAll: () -> Unit, content: @Composable () -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onSeeAll) {
                Text(stringResource(R.string.see_all))
                Spacer(modifier = Modifier.width(2.dp))
                Icon(Icons.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(modifier = Modifier.animateContentSize()) {
            content()
        }
    }
}

@Composable
private fun EmptySectionCard(message: String, actionLabel: String, onAction: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun BudgetGlanceRow(category: Category, spent: Double, limit: Double) {
    val fraction = if (limit > 0) (spent / limit).toFloat().coerceIn(0f, 1f) else 0f
    val barColor = when {
        limit > 0 && spent > limit -> SemanticRed
        fraction > 0.7f -> Color(0xFFF57C00)
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("${category.emoji} ${category.label}", fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${formatInrWhole(spent)} / ${formatInrWhole(limit)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Canvas(modifier = Modifier.fillMaxWidth().height(8.dp)) {
                drawRoundRect(color = SemanticGray.copy(alpha = 0.35f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx()))
                drawRoundRect(
                    color = barColor,
                    size = size.copy(width = size.width * fraction),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
            }
        }
    }
}

@Composable
private fun UpcomingReminderRow(reminder: Reminder) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${reminder.dueDayOfMonth}",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(reminder.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "Due day ${reminder.dueDayOfMonth}" + (reminder.amount?.let { " • ${formatInr(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText
                )
            }
            Icon(Icons.Filled.Receipt, contentDescription = null, tint = SemanticGray)
        }
    }
}