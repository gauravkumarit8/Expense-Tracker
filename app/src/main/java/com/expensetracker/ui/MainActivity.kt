@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.autoexpensetracker.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import com.autoexpensetracker.backup.BackupCrypto
import com.autoexpensetracker.backup.BackupPayload
import com.autoexpensetracker.backup.BackupSerializer
import com.autoexpensetracker.data.AppDatabase
import com.autoexpensetracker.data.Budget
import com.autoexpensetracker.data.BudgetDao
import com.autoexpensetracker.data.Category
import com.autoexpensetracker.data.Direction
import com.autoexpensetracker.data.Reminder
import com.autoexpensetracker.data.ReminderDao
import com.autoexpensetracker.data.Transaction
import com.autoexpensetracker.data.TransactionDao
import com.autoexpensetracker.util.NotificationAccessHelper
import com.autoexpensetracker.util.OnboardingStore
import com.autoexpensetracker.util.BatteryOptimizationHelper
import com.autoexpensetracker.util.AppLockManager
import com.autoexpensetracker.util.BiometricAuthHelper
import com.autoexpensetracker.util.DismissedSuggestionsStore
import com.autoexpensetracker.util.RecurringDetector
import com.autoexpensetracker.util.RecurringSuggestion
import com.autoexpensetracker.util.MonthRange
import com.autoexpensetracker.util.SummaryPeriod
import com.autoexpensetracker.util.SummaryPeriodStore
import com.autoexpensetracker.ads.BannerAdView
import com.autoexpensetracker.ads.ConsentManager
import com.autoexpensetracker.billing.BillingManager
import com.autoexpensetracker.ads.RewardedAdManager
import com.autoexpensetracker.util.AdGate
import com.autoexpensetracker.util.RewardLogic
import com.autoexpensetracker.util.HomeCardKind
import com.autoexpensetracker.util.HomeCardSettings
import com.autoexpensetracker.util.HomeCardStore
import com.autoexpensetracker.util.RewardStore
import com.autoexpensetracker.util.withHidden
import com.autoexpensetracker.update.AppUpdateHelper
import com.autoexpensetracker.review.ReviewHelper
import com.autoexpensetracker.review.ReviewPromptStore
import com.autoexpensetracker.ui.theme.ExpenseTrackerTheme
import com.autoexpensetracker.ui.theme.BrandGreen
import com.autoexpensetracker.ui.theme.SemanticRed
import com.autoexpensetracker.ui.theme.SemanticOrange
import com.autoexpensetracker.ui.theme.SemanticGray
import com.autoexpensetracker.ui.theme.SemanticIndigo
import com.autoexpensetracker.ui.theme.SemanticBrown
import com.autoexpensetracker.ui.theme.SemanticGold
import com.autoexpensetracker.util.BalanceVisibilityStore
import com.autoexpensetracker.util.ThemeMode
import com.autoexpensetracker.util.ThemePreferenceStore
import com.autoexpensetracker.util.DailyCheckInStore
import com.autoexpensetracker.util.HomeNotices
import com.autoexpensetracker.util.WeeklyDigestStore
import com.autoexpensetracker.worker.WeeklyDigestScheduler
import com.autoexpensetracker.worker.DailyCheckInScheduler
import com.autoexpensetracker.util.formatInr
import com.autoexpensetracker.util.formatInrWhole
import com.autoexpensetracker.util.ManualBalanceStore
import com.android.billingclient.api.ProductDetails
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.autoexpensetracker.util.FabScroll

private enum class Screen(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    HOME("Home", Icons.Filled.Home),
    TRANSACTIONS("Transactions", Icons.Filled.List),
    CHARTS("Charts", Icons.Filled.BarChart),
    BUDGETS("Budgets", Icons.Filled.AccountBalanceWallet),
    REMINDERS("Reminders", Icons.Filled.NotificationsActive)
}

class MainActivity : FragmentActivity() {
    private lateinit var billingManager: BillingManager
    private lateinit var appUpdateHelper: AppUpdateHelper

    // Set once UMP consent is resolved (obtained, or not required) AND the
    // Mobile Ads SDK has been initialized — BannerAdView must not render
    // before this is true. A plain Compose-observable property on the
    // Activity (rather than state declared inside setContent) so the
    // ConsentManager callback — which fires asynchronously, independent of
    // any single composition — can update it directly. See
    // ads/ConsentManager.kt and REQUIREMENTS.md ยง2.23.
    private var canRequestAds by mutableStateOf(false)
    // True if this user's region requires an always-available way to
    // revisit their ad-consent choice — drives the Settings "Privacy & Ad
    // Consent" row's visibility.
    private var privacyOptionsRequired by mutableStateOf(false)

    private val updateFlowLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { /* result ignored — a cancelled/failed update flow just means the banner reappears later */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Target API 36 enforces edge-to-edge display unconditionally
        // regardless of this call — but calling it explicitly here, this
        // early, avoids any flash of wrong system-bar styling before
        // Compose's first frame mounts. ExpenseTrackerTheme's own
        // SideEffect (see Theme.kt) re-invokes this with the correct
        // light/dark SystemBarStyle once the resolved theme is known —
        // including a manual dark/light/AMOLED override from Settings,
        // which this earlier, theme-unaware call can't account for on
        // its own. The deprecated android:statusBarColor/
        // navigationBarColor theme attributes, and a legacy
        // window.statusBarColor-setting SideEffect that actively fought
        // against edge-to-edge on every recomposition, were both removed
        // 2026-09-20 after Play Console flagged them directly.
        enableEdgeToEdge()
        val db = AppDatabase.getInstance(applicationContext)
        val transactionDao = db.transactionDao()
        val reminderDao = db.reminderDao()
        val budgetDao = db.budgetDao()

        billingManager = BillingManager(applicationContext)
        billingManager.startConnection()
        appUpdateHelper = AppUpdateHelper(this)

        // Gather/refresh ad consent before anything ad-related can render.
        // requestConsentInfoUpdate() needs this Activity, not just an
        // Application Context, which is why this no longer lives in
        // ExpenseTrackerApp.onCreate. Safe to call on every onCreate — the
        // UMP SDK itself decides whether a form actually needs to show.
        ConsentManager.gatherConsent(this) { resolved ->
            canRequestAds = resolved
            privacyOptionsRequired = ConsentManager.isPrivacyOptionsRequired()
        }

        setContent {
            val outerContext = LocalContext.current
            var themeMode by remember { mutableStateOf(ThemePreferenceStore.get(outerContext)) }

            ExpenseTrackerTheme(themeMode = themeMode) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()

                var appLockEnabled by remember { mutableStateOf(AppLockManager.isEnabled(context)) }
                var dailyCheckInEnabled by remember { mutableStateOf(DailyCheckInStore.isEnabled(context)) }
                var weeklyDigestEnabled by remember { mutableStateOf(WeeklyDigestStore.isEnabled(context)) }
                var weeklyInviteAnswered by remember { mutableStateOf(WeeklyDigestStore.isInviteAnswered(context)) }
                var isUnlocked by remember { mutableStateOf(!appLockEnabled) }
                // Re-lock every time the app leaves the foreground (covers
                // both "user backgrounds the app" and process death/recreate)
                // rather than only on initial launch, so a lost/stolen
                // unlocked phone doesn't leave financial data exposed after
                // switching away and back.
                LifecycleStartEffect(appLockEnabled) {
                    onStopOrDispose { if (appLockEnabled) isUnlocked = false }
                }

                // While App Lock is on, hide the UI from screenshots, screen
                // recording and the Recents thumbnail (which otherwise shows
                // balances and transactions of a "locked" app). Trade-off:
                // the user can't screenshot the app while the lock is on.
                LaunchedEffect(appLockEnabled) {
                    if (appLockEnabled) {
                        this@MainActivity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        this@MainActivity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }

                var notificationAccessGranted by remember { mutableStateOf(NotificationAccessHelper.isEnabled(context)) }
                LifecycleStartEffect(Unit) {
                    notificationAccessGranted = NotificationAccessHelper.isEnabled(context)
                    onStopOrDispose { }
                }

                val isPro by billingManager.isPro.collectAsStateWithLifecycle(initialValue = false)
                val proProducts by billingManager.productDetails.collectAsStateWithLifecycle(initialValue = emptyList())
                val activePurchase by billingManager.activePurchase.collectAsStateWithLifecycle(initialValue = null)
                var showUpgradeDialog by remember { mutableStateOf(false) }
                // 2026-09-07: separate from showUpgradeDialog — tapping the
                // Membership row while already Pro used to incorrectly
                // reopen the "Upgrade to Pro" dialog (nonsensical for an
                // existing subscriber). This drives a distinct
                // ManageSubscriptionDialog instead, see REQUIREMENTS.md ยง12.
                var showManageSubscriptionDialog by remember { mutableStateOf(false) }
                var pendingGatedAction by remember { mutableStateOf<(() -> Unit)?>(null) }

                var showUpdateBanner by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    appUpdateHelper.checkForUpdate(updateFlowLauncher, onUpdateAvailable = { showUpdateBanner = true })
                }

                // Ask for a review once ReviewPolicy's criteria are met (5 real
                // auto-captured transactions, then a 90-day cooldown and a
                // lifetime cap — see ReviewPolicy / ReviewPromptStore).
                //
                // Checked every time the app comes to the FOREGROUND, not only
                // when the Activity is first created. It used to be a
                // LaunchedEffect(Unit), which runs once per Activity creation:
                // transactions captured while the app sat in the background
                // were never noticed on a plain resume, so the prompt could be
                // postponed indefinitely for anyone who rarely kills the app.
                // Held back while the app lock screen is showing, so the Play
                // dialog never appears over the lock. ReviewHelper limits this to one
                // attempt per process, so resuming repeatedly can't spam it.
                LifecycleStartEffect(appLockEnabled, isUnlocked) {
                    if (!appLockEnabled || isUnlocked) {
                        ReviewHelper.requestIfEligible(this@MainActivity)
                    }
                    onStopOrDispose { }
                }

                /** Runs [action] immediately if Pro, otherwise shows the
                 *  upgrade dialog and runs [action] automatically once a
                 *  purchase succeeds. Demonstrated on CSV export as the
                 *  reference example — see REQUIREMENTS.md ยง2.17 for which
                 *  other features are earmarked to use this same gate. */
                fun requirePro(action: () -> Unit) {
                    if (isPro) action() else { pendingGatedAction = action; showUpgradeDialog = true }
                }
                LaunchedEffect(isPro) {
                    if (isPro) { pendingGatedAction?.invoke(); pendingGatedAction = null; showUpgradeDialog = false }
                }

                val snackbarHostState = remember { SnackbarHostState() }

                // ---- Rewarded ads (REQUIREMENTS.md 2026-10-20) ----
                // 1) A free user can use CSV export or import up to 4 times a
                //    calendar month, watching one rewarded ad before each use.
                // 2) After opening Search more than 4 times in a day, a free
                //    user is offered (once a day, optional) one ad for a
                //    banner-free day.
                // Off in a release build until a rewarded ad unit ID is set in AdUnits.
                val rewardedAds = remember { RewardedAdManager(applicationContext) }
                val rewardsEnabled = RewardedAdManager.isConfigured
                var unlock by remember { mutableStateOf(RewardStore.loadUnlock(context)) }
                var dayState by remember { mutableStateOf(RewardStore.loadDayState(context)) }
                var rewardPrompt by remember { mutableStateOf<RewardPrompt?>(null) }
                var showSearchAdPrompt by remember { mutableStateOf(false) }
                val adFreeToday = RewardLogic.isAdFreeToday(dayState, System.currentTimeMillis())

                // Loads only with consent, for free users, once a unit is configured.
                LaunchedEffect(canRequestAds, isPro, rewardsEnabled) {
                    rewardedAds.setAllowed(canRequestAds && !isPro && rewardsEnabled)
                }
                // An open prompt with no ad ready (earlier load failed) tries again.
                LaunchedEffect(rewardPrompt != null || showSearchAdPrompt) {
                    if (rewardPrompt != null || showSearchAdPrompt) rewardedAds.preload()
                }

                fun rewardHint(): String {
                    val now = System.currentTimeMillis()
                    return when {
                        RewardLogic.isUnlockAvailable(unlock, now) -> "Ad watched - tap to use it"
                        RewardLogic.isUnlockSpent(unlock, now) ->
                            "All ${RewardLogic.MONTHLY_UNLOCK_LIMIT} free uses this month are taken - back on the 1st"
                        else -> "Pro feature - watch a short ad to use it (${RewardLogic.usesLeft(unlock, now)} of ${RewardLogic.MONTHLY_UNLOCK_LIMIT} free uses left this month)"
                    }
                }

                /** CSV export / import: Pro, or free up to 4 times a month (an ad each time), or (rewards off) Pro only as before. */
                fun requireProOrReward(featureName: String, action: () -> Unit) {
                    if (isPro) { action(); return }
                    if (!rewardsEnabled) { requirePro(action); return }
                    if (RewardLogic.isUnlockAvailable(unlock, System.currentTimeMillis())) { action(); return }
                    rewardPrompt = RewardPrompt(featureName, action)
                }

                /** Called after an unlocked action has actually completed. */
                fun spendUnlockIfFree() {
                    if (!isPro && rewardsEnabled) unlock = RewardStore.spendUnlock(context)
                }

                fun watchAdForUnlock(prompt: RewardPrompt) {
                    rewardedAds.show(
                        activity = this@MainActivity,
                        onReward = {
                            unlock = RewardStore.earnUnlock(context)
                            rewardPrompt = null
                            prompt.action()
                        },
                        onNoReward = { },
                        onFailed = { scope.launch { snackbarHostState.showSnackbar("Couldn't show the ad. Please try again.") } }
                    )
                }

                fun watchAdForAdFreeDay() {
                    rewardedAds.show(
                        activity = this@MainActivity,
                        onReward = {
                            dayState = RewardStore.grantAdFreeDay(context)
                            showSearchAdPrompt = false
                            scope.launch { snackbarHostState.showSnackbar("Ads in the app are hidden for the rest of today") }
                        },
                        onNoReward = { },
                        onFailed = { scope.launch { snackbarHostState.showSnackbar("Couldn't show the ad. Please try again.") } }
                    )
                }

                /** Counts a Search opening and, at most once a day, offers the ad-free pass. */
                fun onSearchOpened() {
                    if (isPro || !rewardsEnabled || !canRequestAds) return
                    val visits = RewardStore.recordSearchVisit(context)
                    dayState = visits
                    // Only ask when an ad is ready to play, so the offer is never a dead end.
                    if (RewardLogic.shouldPromptSearch(visits, System.currentTimeMillis()) && rewardedAds.isReady) {
                        dayState = RewardStore.markPrompted(context)
                        showSearchAdPrompt = true
                    }
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { }

                /**
                 * Android 13+ drops notifications until the user allows them, and until now the
                 * app only asked when the Reminders tab was opened. So turning on a notification
                 * feature asks right then. Does nothing visible if already allowed.
                 */
                fun askNotificationPermission() {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                fun setWeeklyDigest(wantEnabled: Boolean) {
                    WeeklyDigestStore.setEnabled(context, wantEnabled)
                    weeklyDigestEnabled = wantEnabled
                    if (wantEnabled) {
                        WeeklyDigestScheduler.schedule(context)
                        askNotificationPermission()
                    } else {
                        WeeklyDigestScheduler.cancel(context)
                    }
                }

                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                // null until the database has answered. Without that, "no transactions yet" would be
                // briefly true on every launch and the first-run card would flash for existing users.
                val loadedTransactions: List<Transaction>? by transactionDao.getAll()
                    .collectAsStateWithLifecycle<List<Transaction>?>(initialValue = null)
                val allTransactions: List<Transaction> = loadedTransactions ?: emptyList()
                val transactionsLoaded = loadedTransactions != null
                // One rule for the banner, the Search card and the Settings banner. It
                // includes "at least one transaction": no ads before the app has shown any value.
                val adsAllowed = AdGate.showAds(isPro, canRequestAds, adFreeToday, allTransactions.size)

                // ---- Home cards the user can hide, the salary they entered, "Sort Other" ----
                var homeCards by remember { mutableStateOf(HomeCardStore.load(context)) }
                fun saveHomeCards(next: HomeCardSettings) {
                    homeCards = next
                    HomeCardStore.save(context, next)
                }
                var salaryEditSeed by remember { mutableStateOf<SalarySeed?>(null) }
                var showSortOther by remember { mutableStateOf(false) }

                /** Hides a card and offers Undo; it can also be brought back from Settings > Home screen. */
                fun hideHomeCard(kind: HomeCardKind) {
                    saveHomeCards(homeCards.withHidden(kind, true))
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            "${kind.label} hidden. You can bring it back in Settings > Home screen.",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) saveHomeCards(homeCards.withHidden(kind, false))
                    }
                }
                // Drives the red badge on the Search top-bar icon.
                val needsReviewCount = remember(allTransactions) { allTransactions.count { it.needsReview } }
                var showManualEntry by remember { mutableStateOf(false) }
                var showAddReminder by remember { mutableStateOf(false) }
                var showBackupDialog by remember { mutableStateOf(false) }
                var showImportStatementDialog by remember { mutableStateOf(false) }
                var pendingStatementAccountLabel by remember { mutableStateOf("") }
                var showSettings by remember { mutableStateOf(false) }
                // Full-screen overlay reached from "See all months" on the
                // Transactions tab — mirrors the existing showSettings pattern
                // rather than adding a bottom-nav tab. See ยง2.19.
                var showMonthlyHistory by remember { mutableStateOf(false) }
                // Search (2026-09-03 rework): also an overlay, not a bottom-nav
                // tab that replaces the current screen's content. Opened from a
                // top-bar icon (like Settings) and closes back to whatever
                // screen — Transactions with its current-month list, Charts,
                // Budgets, or Reminders — was showing underneath, rather than
                // discarding it. See REQUIREMENTS.md ยง2.20 amendment.
                var showSearch by remember { mutableStateOf(false) }
                androidx.activity.compose.BackHandler(enabled = showSettings) { showSettings = false }
                androidx.activity.compose.BackHandler(enabled = showMonthlyHistory) { showMonthlyHistory = false }
                androidx.activity.compose.BackHandler(enabled = showSearch) { showSearch = false }

                // The password lives only in memory. The flag survives if Android recreates the
                // screen behind the file picker, so a protected export is never written unprotected.
                var exportPassword by remember { mutableStateOf<String?>(null) }
                var exportProtected by rememberSaveable { mutableStateOf(false) }
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/octet-stream")
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val password = exportPassword
                    exportPassword = null
                    scope.launch {
                        try {
                            if (exportProtected && password == null) {
                                throw IllegalStateException("The password was lost, please export again")
                            }
                            val payload = BackupPayload(
                                exportedAtMillis = System.currentTimeMillis(),
                                transactions = transactionDao.getAllOnce(),
                                reminders = reminderDao.getAllOnce(),
                                budgets = budgetDao.getAllOnce(),
                                manualBalances = ManualBalanceStore.exportAll(context),
                                hiddenBalanceSources = ManualBalanceStore.getHidden(context).toList(),
                                categoryRules = com.autoexpensetracker.util.CategoryRuleStore.exportAll(context)
                            )
                            // File I/O + JSON encoding off the main thread (a
                            // Drive-backed document URI can block for seconds).
                            // A null stream used to fall through silently and
                            // still report "Backup saved" — now it's an error.
                            withContext(Dispatchers.IO) {
                                val out = com.autoexpensetracker.util.FileWrite.openForRewrite(context.contentResolver, uri)
                                    ?: throw IllegalStateException("Could not open the destination file")
                                val plain = BackupSerializer.toJson(payload).toByteArray()
                                val bytes = if (password == null) plain else BackupCrypto.encrypt(plain, password)
                                out.use { it.write(bytes) }
                            }
                            snackbarHostState.showSnackbar("Backup saved (${payload.transactions.size} transactions)")
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar("Export failed: ${e.message}")
                        }
                    }
                }

                // "ALL" for the whole history, or an encoded PdfPeriod for one day /
                // month / year; kept as a string in rememberSaveable so the export
                // survives the Activity being recreated while the file picker is open.
                var pendingCsv by rememberSaveable { mutableStateOf<String?>(null) }
                val csvExportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/csv")
                ) { uri ->
                    val scopeText = pendingCsv
                    pendingCsv = null
                    if (uri == null) return@rememberLauncherForActivityResult
                    val period = com.autoexpensetracker.pdf.PdfPeriods.decode(scopeText) // null = everything
                    scope.launch {
                        try {
                            val all = transactionDao.getAllOnce()
                            val chosen = if (period == null) all else com.autoexpensetracker.pdf.PdfReportBuilder.inPeriod(all, period)
                            withContext(Dispatchers.IO) {
                                val out = com.autoexpensetracker.util.FileWrite.openForRewrite(context.contentResolver, uri)
                                    ?: throw IllegalStateException("Could not open the destination file")
                                out.use { it.write(com.autoexpensetracker.backup.CsvExporter.toBytes(chosen)) }
                            }
                            spendUnlockIfFree()
                            val result = snackbarHostState.showSnackbar(
                                "CSV saved (${chosen.size} transactions)", actionLabel = "Open", duration = SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                try {
                                    context.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW)
                                            .setDataAndType(uri, "text/csv")
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                } catch (e: android.content.ActivityNotFoundException) {
                                    snackbarHostState.showSnackbar("No app installed that can open CSV files")
                                }
                            }
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar("CSV export failed: ${e.message}")
                        }
                    }
                }

                /** CSV for one day / month / year (History screen). Empty periods never open the picker or an ad. */
                fun requestCsv(period: com.autoexpensetracker.pdf.PdfPeriod) {
                    if (com.autoexpensetracker.pdf.PdfReportBuilder.countIn(allTransactions, period) == 0) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "No transactions in ${com.autoexpensetracker.pdf.PdfReportBuilder.periodLabel(period)} to export"
                            )
                        }
                        return
                    }
                    requireProOrReward("CSV export") {
                        pendingCsv = com.autoexpensetracker.pdf.PdfPeriods.encode(period)
                        csvExportLauncher.launch(com.autoexpensetracker.backup.CsvExporter.fileName(period, System.currentTimeMillis()))
                    }
                }

                // Shared by plain and password-protected restores. Throws before changing anything
                // if the backup is from a newer app.
                val restoreBackup: suspend (BackupPayload) -> Unit = { payload ->
                            // Current backup format is 1; refuse anything newer.
                            if (payload.formatVersion > 1) {
                                throw IllegalStateException("This backup was made by a newer version of the app")
                            }

                            // One atomic transaction: previously this deleted all
                            // three tables and then inserted row by row with no
                            // transaction, so a failure or process kill midway
                            // left the user with an empty or half-restored
                            // database and their old data already gone. Now it
                            // either fully applies or rolls back untouched.
                            db.withTransaction {
                                transactionDao.deleteAll()
                                reminderDao.deleteAll()
                                budgetDao.deleteAll()
                                payload.transactions.forEach { transactionDao.insert(it) }
                                payload.reminders.forEach { reminderDao.insert(it) }
                                payload.budgets.forEach { budgetDao.upsert(it) }
                            }
                            // Only when the backup actually carries them (older
                            // backups don't - leave current manual balances alone).
                            payload.manualBalances?.let {
                                ManualBalanceStore.replaceAll(context, it, payload.hiddenBalanceSources.orEmpty().toSet())
                            }
                            // Same rule for category rules: only when the backup has them.
                            payload.categoryRules?.let {
                                com.autoexpensetracker.util.CategoryRuleStore.replaceAll(context, it)
                            }

                            snackbarHostState.showSnackbar("Restored ${payload.transactions.size} transactions")
                }
                var lockedBackup by remember { mutableStateOf<ByteArray?>(null) }
                var lockedBackupError by remember { mutableStateOf<String?>(null) }
                var unlockingBackup by remember { mutableStateOf(false) }

                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    scope.launch {
                        try {
                            // Read + parse off the main thread, and fully validate
                            // BEFORE touching any existing data.
                            val bytes = withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                    ?: throw IllegalStateException("Could not read file")
                            }
                            if (BackupCrypto.isEncrypted(bytes)) {
                                lockedBackupError = null
                                lockedBackup = bytes
                            } else {
                                restoreBackup(withContext(Dispatchers.IO) { BackupSerializer.fromJson(String(bytes, Charsets.UTF_8)) })
                            }
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar("Restore failed: ${e.message}")
                        }
                    }
                }

                val importStatementLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val accountLabel = pendingStatementAccountLabel
                    scope.launch {
                        try {
                            val csvText = withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    BufferedReader(InputStreamReader(input)).readText()
                                } ?: throw IllegalStateException("Could not read file")
                            }
                            // A CSV written by this app's own "Export to CSV" is
                            // recognised by its header and restored in full
                            // (merchant, category, note, tags...); anything else is
                            // treated as a bank statement, as before.
                            val result = withContext(Dispatchers.IO) {
                                if (com.autoexpensetracker.importer.OwnCsv.looksLikeOwnExport(csvText)) {
                                    com.autoexpensetracker.importer.OwnCsvImporter.import(transactionDao, csvText)
                                } else {
                                    com.autoexpensetracker.importer.StatementImporter.import(transactionDao, csvText, accountLabel)
                                }
                            }
                            spendUnlockIfFree()
                            val message = buildString {
                                append("Imported ${result.imported} transactions")
                                if (result.skippedAsDuplicate > 0) append(", ${result.skippedAsDuplicate} already had a matching transaction")
                                if (result.skippedUnparseable > 0) append(", ${result.skippedUnparseable} rows couldn't be read")
                            }
                            snackbarHostState.showSnackbar(message)
                        } catch (e: com.autoexpensetracker.importer.StatementCsvParser.ParseException) {
                            snackbarHostState.showSnackbar("Couldn't read this file: ${e.message}")
                        } catch (e: com.autoexpensetracker.importer.OwnCsv.ParseException) {
                            snackbarHostState.showSnackbar("Couldn't read this file: ${e.message}")
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar("Import failed: ${e.message}")
                        }
                    }
                }

                // ---- PDF report export (History screen) ----
                // The period is kept as a string in rememberSaveable so the export
                // survives the Activity being recreated while the system file
                // picker is open.
                var pendingPdf by rememberSaveable { mutableStateOf<String?>(null) }
                val pdfExportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/pdf")
                ) { uri ->
                    val period = com.autoexpensetracker.pdf.PdfPeriods.decode(pendingPdf)
                    pendingPdf = null
                    if (uri == null || period == null) return@rememberLauncherForActivityResult
                    scope.launch {
                        try {
                            val snapshot = transactionDao.getAllOnce()
                            withContext(Dispatchers.IO) {
                                val out = com.autoexpensetracker.util.FileWrite.openForRewrite(context.contentResolver, uri)
                                    ?: throw IllegalStateException("Could not open the destination file")
                                out.use { com.autoexpensetracker.pdf.PdfReportWriter.export(snapshot, period, it) }
                            }
                            val result = snackbarHostState.showSnackbar(
                                "PDF saved", actionLabel = "Open", duration = SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                try {
                                    context.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW)
                                            .setDataAndType(uri, "application/pdf")
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                } catch (e: android.content.ActivityNotFoundException) {
                                    snackbarHostState.showSnackbar("No app installed that can open PDF files")
                                }
                            }
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar("PDF export failed: ${e.message}")
                        }
                    }
                }

                fun requestPdf(period: com.autoexpensetracker.pdf.PdfPeriod) {
                    // An empty period never reaches the file picker or the upgrade prompt.
                    if (com.autoexpensetracker.pdf.PdfReportBuilder.countIn(allTransactions, period) == 0) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "No transactions in ${com.autoexpensetracker.pdf.PdfReportBuilder.periodLabel(period)} to export"
                            )
                        }
                        return
                    }
                    val start = {
                        pendingPdf = com.autoexpensetracker.pdf.PdfPeriods.encode(period)
                        pdfExportLauncher.launch(com.autoexpensetracker.pdf.PdfReportBuilder.fileName(period))
                    }
                    if (com.autoexpensetracker.pdf.PdfAccessPolicy.isFree(period, System.currentTimeMillis())) start() else requirePro(start)
                }

                val isLocked = appLockEnabled && !isUnlocked

                // First-launch disclosure flow (2026-09-04) — explains what
                // the app reads from notifications and why, before ever
                // prompting for Notification Access. Tracks "has seen the
                // explanation," not "has granted access" — declining on the
                // last page still marks onboarding complete; the existing
                // OnboardingBanner on the Transactions screen keeps
                // reminding them afterward. See REQUIREMENTS.md ยง2.22.
                var hasCompletedOnboarding by remember { mutableStateOf(OnboardingStore.hasCompleted(context)) }

                if (!hasCompletedOnboarding) {
                    OnboardingScreen(
                        notificationAccessGranted = notificationAccessGranted,
                        onEnableNotificationAccess = { context.startActivity(NotificationAccessHelper.settingsIntent()) },
                        onOpenAppInfo = { context.startActivity(BatteryOptimizationHelper.appInfoIntent(context)) },
                        onFinish = {
                            OnboardingStore.setCompleted(context)
                            hasCompletedOnboarding = true
                        }
                    )
                } else {
                // The add button steps aside while a list scrolls down; each tab starts with it showing.
                var fabVisible by remember(screen) { mutableStateOf(true) }
                val fabScroll = remember(screen) {
                    object : NestedScrollConnection {
                        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                            fabVisible = FabScroll.visibleAfter(fabVisible, consumed.y, available.y)
                            return Offset.Zero
                        }
                    }
                }
                Scaffold(
                    modifier = Modifier.nestedScroll(fabScroll),
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    when {
                                        isLocked -> "Expense Tracker"
                                        showSettings -> "Settings"
                                        showMonthlyHistory -> "History"
                                        showSearch -> "Search"
                                        else -> screen.label
                                    }
                                )
                            },
                            navigationIcon = {
                                if (!isLocked && (showSettings || showMonthlyHistory || showSearch)) {
                                    IconButton(onClick = { showSettings = false; showMonthlyHistory = false; showSearch = false }) {
                                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                                    }
                                }
                            },
                            actions = {
                                if (!isLocked && !showSettings && !showMonthlyHistory && !showSearch) {
                                    // Search icon lives in the top bar rather than
                                    // the bottom nav (2026-09-03 rework) — tapping
                                    // it opens SearchReviewScreen as an overlay on
                                    // top of whatever screen is currently showing,
                                    // closing back to it afterward, instead of
                                    // replacing the current-month Transactions view
                                    // with a separate destination. Badge mirrors
                                    // the old always-visible needs-review count.
                                    IconButton(onClick = { showSearch = true; onSearchOpened() }) {
                                        if (needsReviewCount > 0) {
                                            BadgedBox(badge = {
                                                Badge(containerColor = MaterialTheme.colorScheme.error) {
                                                    Text(if (needsReviewCount > 99) "99+" else "$needsReviewCount")
                                                }
                                            }) {
                                                Icon(Icons.Filled.Search, contentDescription = "Search & review")
                                            }
                                        } else {
                                            Icon(Icons.Filled.Search, contentDescription = "Search")
                                        }
                                    }
                                    IconButton(onClick = { showSettings = true }) {
                                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                                    }
                                }
                            }
                        )
                    },
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!showSettings && !showMonthlyHistory && !showSearch && !isLocked) {
                          Column {
                            // One banner for all five tabs, above the nav bar.
                            // Free users only, and only once UMP consent is
                            // resolved (canRequestAds). Lives here, not inside
                            // each screen, so the ad is loaded once and keeps
                            // showing while the user switches tabs.
                            if (adsAllowed) {
                                BannerAdView()
                            }
                            NavigationBar {
                                Screen.entries.forEach { s ->
                                    NavigationBarItem(
                                        selected = screen == s,
                                        onClick = {
                                            screen = s
                                            // Budgets too: budget warnings are notifications, and were silently dropped on Android 13+ for anyone who never opened Reminders.
                                            if ((s == Screen.REMINDERS || s == Screen.BUDGETS) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        },
                                        icon = { Icon(s.icon, contentDescription = s.label) },
                                        label = { Text(s.label, fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                          }
                        }
                    },
                    floatingActionButton = {
                        if (!showSettings && !showMonthlyHistory && !showSearch && !isLocked) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = fabVisible,
                                enter = androidx.compose.animation.scaleIn(),
                                exit = androidx.compose.animation.scaleOut()
                            ) {
                                when (screen) {
                                    Screen.HOME, Screen.TRANSACTIONS -> FloatingActionButton(onClick = { showManualEntry = true }) {
                                        Icon(Icons.Filled.Add, contentDescription = "Add cash transaction")
                                    }
                                    Screen.REMINDERS -> FloatingActionButton(onClick = { showAddReminder = true }) {
                                        Icon(Icons.Filled.Add, contentDescription = "Add reminder")
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                ) { padding ->
                    Surface(modifier = Modifier.fillMaxSize().padding(padding), color = MaterialTheme.colorScheme.surfaceVariant) {
                        if (isLocked) {
                            LockScreen(
                                onUnlockClick = {
                                    if (AppLockManager.deviceHasNoCredential(context)) {
                                        // The device screen lock / biometrics were
                                        // removed after App Lock was enabled, so
                                        // there is nothing to authenticate with and
                                        // the user would be locked out permanently.
                                        // With no device credential the phone is
                                        // open to anyone anyway, so turn the lock off.
                                        AppLockManager.setEnabled(context, false)
                                        appLockEnabled = false
                                        isUnlocked = true
                                        return@LockScreen
                                    }
                                    BiometricAuthHelper.authenticate(
                                        activity = this@MainActivity,
                                        onSuccess = { isUnlocked = true },
                                        onError = { /* cancelled or failed — stays locked, user can retry */ }
                                    )
                                }
                            )
                        } else if (showSettings) {
                            SettingsScreen(
                                homeCards = homeCards,
                                onHomeCardShown = { kind, shown -> saveHomeCards(homeCards.withHidden(kind, !shown)) },
                                onEditSalaryManually = {
                                    val mine = homeCards.salaryOverride
                                    salaryEditSeed = SalarySeed(mine?.amount, mine?.dateMillis ?: System.currentTimeMillis())
                                },
                                notificationAccessGranted = notificationAccessGranted,
                                onEnableNotificationAccess = { context.startActivity(NotificationAccessHelper.settingsIntent()) },
                                // Both rows are now hidden entirely for
                                // free-tier users inside SettingsScreen (see
                                // ยง2.17 amendment) — requirePro here is a
                                // defensive fallback, not the primary gate,
                                // in case either is ever reached another way.
                                onBackupRestoreClick = { requirePro { showBackupDialog = true } },
                                onCsvExportClick = {
                                    // Nothing to export: say so before the picker or an ad.
                                    if (allTransactions.isEmpty()) {
                                        scope.launch { snackbarHostState.showSnackbar("No transactions to export yet") }
                                    } else {
                                        requireProOrReward("CSV export") {
                                            pendingCsv = "ALL"
                                            csvExportLauncher.launch(
                                                com.autoexpensetracker.backup.CsvExporter.fileName(null, System.currentTimeMillis())
                                            )
                                        }
                                    }
                                },
                                onImportStatementClick = {
                                    requireProOrReward("CSV import") {
                                        pendingStatementAccountLabel = ""
                                        showImportStatementDialog = true
                                    }
                                },
                                isPro = isPro,
                                rewardsEnabled = rewardsEnabled,
                                rewardHint = rewardHint(),
                                onUpgradeClick = { if (isPro) showManageSubscriptionDialog = true else showUpgradeDialog = true },
                                appLockEnabled = appLockEnabled,
                                canUseAppLock = AppLockManager.canUseAppLock(context),
                                onAppLockToggle = { wantEnabled ->
                                    if (wantEnabled) {
                                        BiometricAuthHelper.authenticate(
                                            activity = this@MainActivity,
                                            title = "Confirm to enable App Lock",
                                            subtitle = "Verify it's you before turning this on",
                                            onSuccess = {
                                                AppLockManager.setEnabled(context, true)
                                                appLockEnabled = true
                                            }
                                        )
                                    } else if (AppLockManager.deviceHasNoCredential(context)) {
                                        // Nothing to authenticate with (see LockScreen
                                        // handler above) - allow turning it off.
                                        AppLockManager.setEnabled(context, false)
                                        appLockEnabled = false
                                    } else {
                                        // Turning the lock OFF now needs the same
                                        // verification as turning it on; before, anyone
                                        // holding the unlocked phone could disable it.
                                        BiometricAuthHelper.authenticate(
                                            activity = this@MainActivity,
                                            title = "Confirm to turn off App Lock",
                                            subtitle = "Verify it's you before turning this off",
                                            onSuccess = {
                                                AppLockManager.setEnabled(context, false)
                                                appLockEnabled = false
                                            }
                                        )
                                    }
                                },
                                onDeleteAllData = {
                                    scope.launch {
                                        db.withTransaction {
                                            transactionDao.deleteAll()
                                            reminderDao.deleteAll()
                                            budgetDao.deleteAll()
                                        }
                                        // These live in SharedPreferences, outside the
                                        // encrypted DB, and hold bank names, balances and
                                        // merchant names - they used to survive "Delete
                                        // all data".
                                        ManualBalanceStore.clearAll(context)
                                        com.autoexpensetracker.util.DismissedSuggestionsStore.clearAll(context)
                                        com.autoexpensetracker.util.BudgetWarningStore.clearAll(context)
                                        com.autoexpensetracker.util.PriceChangeStore.clearAll(context)
                                        com.autoexpensetracker.util.RecentSearchStore.clearAll(context)
                                        com.autoexpensetracker.util.CategoryRuleStore.clearAll(context)
                                        // The salary entered by hand is financial information: wipe it too.
                                        HomeCardStore.clearAll(context)
                                        homeCards = HomeCardSettings()
                                        snackbarHostState.showSnackbar("All data deleted")
                                    }
                                },
                                canRequestAds = adsAllowed,
                                privacyOptionsRequired = privacyOptionsRequired,
                                themeMode = themeMode,
                                onThemeModeChange = { newMode ->
                                    ThemePreferenceStore.set(outerContext, newMode)
                                    themeMode = newMode
                                },
                                dailyCheckInEnabled = dailyCheckInEnabled,
                                onDailyCheckInToggle = { wantEnabled ->
                                    DailyCheckInStore.setEnabled(context, wantEnabled)
                                    dailyCheckInEnabled = wantEnabled
                                    if (wantEnabled) {
                                        DailyCheckInScheduler.schedule(context)
                                        askNotificationPermission()
                                    } else {
                                        DailyCheckInScheduler.cancel(context)
                                    }
                                },
                                weeklyDigestEnabled = weeklyDigestEnabled,
                                onWeeklyDigestToggle = { setWeeklyDigest(it) },
                                onShowPrivacyOptions = {
                                    ConsentManager.showPrivacyOptionsForm(this@MainActivity) {
                                        // Re-resolve after the user
                                        // potentially changed their choice —
                                        // gatherConsent's callback updates
                                        // both canRequestAds and
                                        // privacyOptionsRequired once done.
                                        ConsentManager.gatherConsent(this@MainActivity) { resolved ->
                                            canRequestAds = resolved
                                            privacyOptionsRequired = ConsentManager.isPrivacyOptionsRequired()
                                        }
                                    }
                                }
                            )
                        } else if (showMonthlyHistory) {
                            MonthlyHistoryScreen(
                                transactionDao = transactionDao,
                                allTransactions = allTransactions,
                                isPro = isPro,
                                onExportPdf = { requestPdf(it) },
                                onExportCsv = { requestCsv(it) }
                            )
                        } else if (showSearch) {
                            // Overlay, not a destination screen (2026-09-03) —
                            // closes back to whatever `screen` was already
                            // selected underneath (see the Back handling above).
                            SearchReviewScreen(
                                transactionDao = transactionDao,
                                allTransactions = allTransactions,
                                // Same rule as the banner: free users, consent resolved, not in an ad-free day.
                                showAds = adsAllowed
                            )
                        } else {
                            when (screen) {
                                Screen.HOME -> DashboardScreen(
                                    budgetDao = budgetDao,
                                    reminderDao = reminderDao,
                                    allTransactions = allTransactions,
                                    onSeeAllTransactions = { screen = Screen.TRANSACTIONS },
                                    onSeeCharts = { screen = Screen.CHARTS },
                                    onSeeBudgets = { screen = Screen.BUDGETS },
                                    onSeeReminders = { screen = Screen.REMINDERS },
                                    onAddTransaction = { showManualEntry = true },
                                    notificationAccessGranted = notificationAccessGranted,
                                    transactionsLoaded = transactionsLoaded,
                                    onEnableNotificationAccess = { context.startActivity(NotificationAccessHelper.settingsIntent()) },
                                    onImportHistory = {
                                        requireProOrReward("CSV import") {
                                            pendingStatementAccountLabel = ""
                                            showImportStatementDialog = true
                                        }
                                    },
                                    onOpenSettings = { showSettings = true },
                                    showWeeklyInvite = HomeNotices.shouldInviteWeekly(allTransactions.size, weeklyDigestEnabled, weeklyInviteAnswered),
                                    onWeeklyInviteAccept = {
                                        WeeklyDigestStore.setInviteAnswered(context)
                                        weeklyInviteAnswered = true
                                        setWeeklyDigest(true)
                                    },
                                    onWeeklyInviteDismiss = {
                                        WeeklyDigestStore.setInviteAnswered(context)
                                        weeklyInviteAnswered = true
                                    },
                                    showCaptureOffWarning = HomeNotices.shouldWarnCaptureOff(
                                        transactionsLoaded = transactionsLoaded,
                                        autoCapturedCount = remember(allTransactions.size) { ReviewPromptStore.capturedCount(context) },
                                        accessGranted = notificationAccessGranted
                                    ),
                                    homeCards = homeCards,
                                    onHideCard = { hideHomeCard(it) },
                                    onEditSalary = { current ->
                                        salaryEditSeed = SalarySeed(current?.amount, current?.timestampMillis ?: System.currentTimeMillis())
                                    },
                                    onSortOther = { showSortOther = true }
                                )
                                Screen.TRANSACTIONS -> TransactionsScreen(
                                    transactionDao = transactionDao,
                                    allTransactions = allTransactions,
                                    notificationAccessGranted = notificationAccessGranted,
                                    onEnableNotificationAccess = { context.startActivity(NotificationAccessHelper.settingsIntent()) },
                                    onSeeAllMonths = { showMonthlyHistory = true }
                                )
                                Screen.CHARTS -> ChartsScreen(allTransactions)
                                Screen.BUDGETS -> BudgetsScreen(budgetDao, allTransactions)
                                Screen.REMINDERS -> RemindersScreen(reminderDao, allTransactions)
                            }
                        }
                    }

                    if (showManualEntry) {
                        ManualEntryDialog(
                            onDismiss = { showManualEntry = false },
                            onSave = { tx ->
                                scope.launch {
                                    val id = transactionDao.insert(tx)
                                    if (id > 0) {
                                        com.autoexpensetracker.util.UnusualSpendDetector.checkAndNotify(context, transactionDao, tx.copy(id = id))
                                    }
                                }
                                showManualEntry = false
                            }
                        )
                    }
                    if (showAddReminder) {
                        AddReminderDialog(
                            onDismiss = { showAddReminder = false },
                            onSave = { r -> scope.launch { reminderDao.insert(r) }; showAddReminder = false }
                        )
                    }
                    if (showBackupDialog) {
                        BackupRestoreDialog(
                            onDismiss = { showBackupDialog = false },
                            onExport = { password ->
                                exportPassword = password
                                exportProtected = password != null
                                val extension = if (password != null) "etbackup" else "json"
                                val filename = "expense_tracker_backup_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.$extension"
                                exportLauncher.launch(filename)
                                showBackupDialog = false
                            },
                            onImport = {
                                importLauncher.launch(arrayOf("*/*"))
                                showBackupDialog = false
                            }
                        )
                    }
                    lockedBackup?.let { bytes ->
                        RestorePasswordDialog(
                            error = lockedBackupError,
                            busy = unlockingBackup,
                            onDismiss = { lockedBackup = null },
                            onRestore = { password ->
                                unlockingBackup = true
                                scope.launch {
                                    try {
                                        val payload = withContext(Dispatchers.Default) {
                                            BackupSerializer.fromJson(String(BackupCrypto.decrypt(bytes, password), Charsets.UTF_8))
                                        }
                                        lockedBackup = null
                                        restoreBackup(payload)
                                    } catch (e: java.security.GeneralSecurityException) {
                                        lockedBackupError = "Wrong password, or the file is damaged"
                                    } catch (e: Exception) {
                                        lockedBackup = null
                                        snackbarHostState.showSnackbar("Restore failed: ${e.message}")
                                    } finally {
                                        unlockingBackup = false
                                    }
                                }
                            }
                        )
                    }
                    if (showImportStatementDialog) {
                        ImportStatementDialog(
                            accountLabel = pendingStatementAccountLabel,
                            onAccountLabelChange = { pendingStatementAccountLabel = it },
                            onDismiss = { showImportStatementDialog = false },
                            onChooseFile = {
                                showImportStatementDialog = false
                                importStatementLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain"))
                            }
                        )
                    }
                    rewardPrompt?.let { prompt ->
                        RewardedUnlockDialog(
                            featureName = prompt.featureName,
                            spentThisMonth = RewardLogic.isUnlockSpent(unlock, System.currentTimeMillis()),
                            usesLeft = RewardLogic.usesLeft(unlock, System.currentTimeMillis()),
                            monthlyLimit = RewardLogic.MONTHLY_UNLOCK_LIMIT,
                            adReady = rewardedAds.isReady,
                            onWatchAd = { watchAdForUnlock(prompt) },
                            onUpgrade = { rewardPrompt = null; requirePro(prompt.action) },
                            onDismiss = { rewardPrompt = null }
                        )
                    }
                    if (showSearchAdPrompt) {
                        SearchAdPromptDialog(
                            adReady = rewardedAds.isReady,
                            onWatchAd = { watchAdForAdFreeDay() },
                            onDismiss = { showSearchAdPrompt = false }
                        )
                    }
                    salaryEditSeed?.let { seed ->
                        SalaryEditDialog(
                            initialAmount = seed.amount,
                            initialDateMillis = seed.dateMillis,
                            hasCustom = homeCards.salaryOverride != null,
                            onSave = { saveHomeCards(homeCards.copy(salaryOverride = it, salaryHidden = false)); salaryEditSeed = null },
                            onUseAutomatic = { saveHomeCards(homeCards.copy(salaryOverride = null)); salaryEditSeed = null },
                            onDismiss = { salaryEditSeed = null }
                        )
                    }
                    if (showSortOther) {
                        SortOtherDialog(
                            allTransactions = allTransactions,
                            transactionDao = transactionDao,
                            onDismiss = { showSortOther = false }
                        )
                    }
                    if (showUpgradeDialog) {
                        UpgradeDialog(
                            products = proProducts,
                            onDismiss = { showUpgradeDialog = false; pendingGatedAction = null },
                            onSelectProduct = { product -> billingManager.launchPurchaseFlow(this@MainActivity, product) }
                        )
                    }
                    if (showManageSubscriptionDialog) {
                        ManageSubscriptionDialog(
                            activeProductId = activePurchase?.products?.firstOrNull(),
                            products = proProducts,
                            onSwitchPlan = { newProduct ->
                                billingManager.launchPlanChangeFlow(this@MainActivity, newProduct)
                                showManageSubscriptionDialog = false
                            },
                            onManageOnPlayStore = {
                                context.startActivity(billingManager.manageSubscriptionsIntent())
                                showManageSubscriptionDialog = false
                            },
                            onDismiss = { showManageSubscriptionDialog = false }
                        )
                    }
                    LaunchedEffect(showUpdateBanner) {
                        if (showUpdateBanner) {
                            snackbarHostState.showSnackbar("An update is downloading in the background")
                            showUpdateBanner = false
                        }
                    }
                }
            }
                } // end else (hasCompletedOnboarding)
        }
    }

    override fun onResume() {
        super.onResume()
        // Completes a FLEXIBLE update that finished downloading while the
        // app was backgrounded — a no-op if nothing is pending.
        if (::appUpdateHelper.isInitialized) appUpdateHelper.completeUpdateIfDownloaded()
        // Pick up subscription changes made outside the app (cancelled /
        // renewed / bought on another device) and reconnect to Play if the
        // billing service dropped.
        if (::billingManager.isInitialized) billingManager.refreshEntitlement()
    }

    override fun onDestroy() {
        billingManager.endConnection()
        super.onDestroy()
    }
}

/** A Pro action waiting for the user to choose between watching an ad and upgrading. */
private class RewardPrompt(val featureName: String, val action: () -> Unit)

/** What the salary dialog opens with: the amount (if any) and the day. */
private class SalarySeed(val amount: Double?, val dateMillis: Long)
