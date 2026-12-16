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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.autoexpensetracker.listener.CaptureDiagnosis
import com.autoexpensetracker.listener.CaptureHealthStore
import com.autoexpensetracker.listener.CaptureVerdict
import com.autoexpensetracker.listener.OemSettings
import com.autoexpensetracker.util.RelativeTime
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import com.autoexpensetracker.util.HomeCardKind
import com.autoexpensetracker.util.HomeCardSettings
import com.autoexpensetracker.util.isHidden
import com.autoexpensetracker.util.CategoryRuleStore
import com.autoexpensetracker.util.DismissedSuggestionsStore
import com.autoexpensetracker.util.RecurringDetector
import com.autoexpensetracker.util.RecurringSuggestion
import com.autoexpensetracker.util.MonthRange
import com.autoexpensetracker.util.SummaryPeriod
import com.autoexpensetracker.util.SummaryPeriodStore
import com.autoexpensetracker.ads.BannerAdView
import com.autoexpensetracker.ads.ConsentManager
import com.autoexpensetracker.billing.BillingManager
import com.autoexpensetracker.update.AppUpdateHelper
import com.autoexpensetracker.review.ReviewHelper
import com.autoexpensetracker.review.ReviewPromptStore
import com.autoexpensetracker.ui.theme.ExpenseTrackerTheme
import com.autoexpensetracker.ui.theme.BrandGreen
import com.autoexpensetracker.ui.theme.MutedText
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
import com.autoexpensetracker.worker.DailyCheckInScheduler
import com.autoexpensetracker.util.formatInr
import com.autoexpensetracker.util.formatInrWhole
import com.autoexpensetracker.util.ManualBalanceStore
import com.android.billingclient.api.ProductDetails
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.ui.res.stringResource
import com.autoexpensetracker.R

// ---------- BACKUP & RESTORE ----------

@Composable
internal fun BackupRestoreDialog(onDismiss: () -> Unit, onExport: (password: String?) -> Unit, onImport: () -> Unit) {
    var confirmingImport by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val problem = BackupCrypto.passwordProblem(password, repeat)

    if (confirmingImport) {
        AlertDialog(
            onDismissRequest = { confirmingImport = false },
            title = { Text(stringResource(R.string.restore_from_backup)) },
            text = { Text(stringResource(R.string.this_replaces_all_current_transactions)) },
            confirmButton = {
                TextButton(onClick = { confirmingImport = false; onImport() }) {
                    Text(stringResource(R.string.replace_everything), color = SemanticRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmingImport = false }) { Text(stringResource(R.string.cancel)) } }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.export_saves_all_your_data),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = SemanticOrange.copy(alpha = 0.12f)) {
                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = SemanticOrange, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.without_a_password_anyone_who),
                            style = MaterialTheme.typography.bodySmall, color = SemanticBrown
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                PasswordField(password, "Password (optional)") { password = it }
                Spacer(modifier = Modifier.height(8.dp))
                PasswordField(repeat, "Repeat password") { repeat = it }
                if (password.isNotEmpty() && problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = SemanticRed)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onExport(password.takeIf { it.isNotEmpty() }) }, enabled = problem == null) {
                Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.export))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmingImport = true }) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.restore))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        }
    )
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
}

/** Asked when the chosen backup file is password protected. */
@Composable
internal fun RestorePasswordDialog(error: String?, busy: Boolean, onDismiss: () -> Unit, onRestore: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_password)) },
        text = {
            Column {
                PasswordField(password, "Password") { password = it }
                if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = SemanticRed)
            }
        },
        confirmButton = {
            TextButton(onClick = { onRestore(password) }, enabled = !busy && password.isNotEmpty()) {
                Text(if (busy) "Opening…" else "Restore")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

// ---------- IMPORT BANK STATEMENT ----------

/**
 * Collects an optional account label before handing off to the system file
 * picker. The label becomes the imported rows' `bankOrSource` — giving it
 * the SAME name already used elsewhere in the app for this account (e.g.
 * "HDFCBK") lets the imported balance history merge with notification-
 * captured history for that account on the Charts screen instead of
 * showing up as a separate, unrelated pseudo-account.
 */
@Composable
internal fun ImportStatementDialog(
    accountLabel: String,
    onAccountLabelChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onChooseFile: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_transactions)) },
        text = {
            Column {
                Text(
                    "Moving to a new phone? Choose a file made by \"Export to CSV\" on your old phone. " +
                        "Every transaction comes back with its merchant, category, notes and tags. " +
                        "Anything already in the app is skipped, so importing the same file twice is safe.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "You can also import a CSV statement downloaded from your bank to backfill history from before you installed the app. " +
                        "Common HDFC/ICICI/SBI/Axis-style column layouts are recognized automatically.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = accountLabel,
                    onValueChange = onAccountLabelChange,
                    label = { Text(stringResource(R.string.account_name_bank_statements_only)) },
                    placeholder = { Text(stringResource(R.string.eg_hdfc_savings)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Bank statement rows that look like ones already captured from a notification (same date, amount, and direction) are skipped automatically. " +
                        "The CSV carries transactions only; reminders and budgets move with Backup & Restore.",
                    style = MaterialTheme.typography.bodySmall, color = MutedText
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onChooseFile) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.choose_file))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

// ---------- SETTINGS SCREEN ----------

@Composable
internal fun SettingsScreen(
    homeCards: HomeCardSettings,
    onHomeCardShown: (HomeCardKind, Boolean) -> Unit,
    onEditSalaryManually: () -> Unit,
    notificationAccessGranted: Boolean,
    onEnableNotificationAccess: () -> Unit,
    onBackupRestoreClick: () -> Unit,
    onCsvExportClick: () -> Unit,
    onImportStatementClick: () -> Unit,
    isPro: Boolean,
    rewardsEnabled: Boolean,
    rewardHint: String,
    onUpgradeClick: () -> Unit,
    appLockEnabled: Boolean,
    canUseAppLock: Boolean,
    onAppLockToggle: (Boolean) -> Unit,
    onDeleteAllData: () -> Unit,
    canRequestAds: Boolean,
    privacyOptionsRequired: Boolean,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    dailyCheckInEnabled: Boolean,
    onDailyCheckInToggle: (Boolean) -> Unit,
    weeklyDigestEnabled: Boolean,
    onWeeklyDigestToggle: (Boolean) -> Unit,
    onShowPrivacyOptions: () -> Unit
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showCaptureStatus by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }

    if (showThemePicker) {
        ThemePickerDialog(
            current = themeMode,
            onDismiss = { showThemePicker = false },
            onSelect = { mode -> onThemeModeChange(mode); showThemePicker = false }
        )
    }

    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "—"
        } catch (e: Exception) { "—" }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        item {
            Text(stringResource(R.string.membership), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            SettingsRow(
                icon = if (isPro) Icons.Filled.WorkspacePremium else Icons.Filled.Star,
                title = if (isPro) "Expense Tracker Pro" else "Upgrade to Pro",
                subtitle = if (isPro) "Thanks for supporting the app!" else "Ad-free, backup & restore, CSV import/export, full PDF reports",
                onClick = onUpgradeClick,
                tint = if (isPro) SemanticGold else SemanticIndigo
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Text(stringResource(R.string.appearance), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            SettingsRow(
                icon = Icons.Filled.DarkMode,
                title = stringResource(R.string.theme),
                subtitle = when (themeMode) {
                    ThemeMode.SYSTEM -> "System default"
                    ThemeMode.LIGHT -> "Light"
                    ThemeMode.DARK -> "Dark"
                    ThemeMode.AMOLED -> "AMOLED (pure black)"
                },
                onClick = { showThemePicker = true }
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        item {
            SettingsToggleRow(
                icon = Icons.Filled.NotificationsActive,
                title = stringResource(R.string.daily_checkin_reminder),
                subtitle = if (dailyCheckInEnabled) "A daily nudge to review today's spending" else "Get a daily nudge to review your spending",
                checked = dailyCheckInEnabled,
                enabled = true,
                onCheckedChange = onDailyCheckInToggle
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        item {
            SettingsToggleRow(
                icon = Icons.Filled.NotificationsActive,
                title = stringResource(R.string.weekly_summary),
                subtitle = if (weeklyDigestEnabled) "A Sunday-evening summary of your week's spending" else "Get one short summary of your spending each week",
                checked = weeklyDigestEnabled,
                enabled = true,
                onCheckedChange = onWeeklyDigestToggle
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Text(stringResource(R.string.home_screen), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
        }
        for (kind in HomeCardKind.values()) {
            item(key = "homecard-" + kind.name) {
                SettingsToggleRow(
                    icon = Icons.Filled.Home,
                    title = kind.label,
                    subtitle = when (kind) {
                        HomeCardKind.PACE -> "Where this month's spending is heading"
                        HomeCardKind.SALARY -> "What you have spent since your salary arrived"
                        HomeCardKind.OTHER -> "A prompt to categorise uncategorised spending"
                    },
                    checked = !homeCards.isHidden(kind),
                    enabled = true,
                    onCheckedChange = { shown -> onHomeCardShown(kind, shown) }
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
        item {
            val custom = homeCards.salaryOverride
            SettingsRow(
                icon = Icons.Filled.Edit,
                title = stringResource(R.string.set_your_salary_manually),
                subtitle = if (custom == null) "Automatic. Tap to enter the amount and date yourself" else "Using ${formatInrWhole(custom.amount)}. Tap to change or go back to automatic",
                onClick = onEditSalaryManually
            )
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            Text(stringResource(R.string.security), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            SettingsToggleRow(
                icon = Icons.Filled.Fingerprint,
                title = stringResource(R.string.app_lock),
                subtitle = if (!canUseAppLock) "Set up a fingerprint, face unlock, or screen lock in your device settings first"
                    else if (appLockEnabled) "Biometric or device PIN required to open the app"
                    else "Require biometric or device PIN to open the app",
                checked = appLockEnabled,
                enabled = canUseAppLock,
                onCheckedChange = onAppLockToggle
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Text(stringResource(R.string.data_privacy), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
        }
        // Backup & Restore and CSV Export are Pro-only (REQUIREMENTS.md
        // ยง2.17 amendment, 2026-09-02) — fully hidden for free-tier users
        // rather than shown grayed-out with an upsell nudge. That's a
        // deliberate simplicity tradeoff, not a limitation of the
        // requirePro() gate itself (see the tradeoff note in the Decision
        // Log if reconsidering a grayed-out variant later).
        item {
            val ruleContext = LocalContext.current
            var showRules by remember { mutableStateOf(false) }
            // Re-read when the dialog closes so the count reflects removals.
            val ruleCount = remember(showRules) { CategoryRuleStore.getAll(ruleContext).size }
            SettingsRow(
                icon = Icons.Filled.Rule,
                title = stringResource(R.string.category_rules),
                subtitle = if (ruleCount == 0) "Merchants that always use a fixed category" else "$ruleCount merchant${if (ruleCount == 1) "" else "s"} always use a fixed category",
                onClick = { showRules = true }
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (showRules) CategoryRulesDialog(onDismiss = { showRules = false })
        }
        if (isPro) {
            item {
                SettingsRow(
                    icon = Icons.Filled.CloudSync,
                    title = stringResource(R.string.backup_restore),
                    subtitle = stringResource(R.string.export_or_restore_your_data),
                    onClick = onBackupRestoreClick
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        // 2026-10-20: CSV export and import are also shown to free users when
        // rewarded ads are available, because those two can be used up to 4
        // times a month, watching an ad each time (see RewardLogic). Backup & Restore stays
        // Pro-only and hidden. When rewarded ads are not configured the rows
        // stay hidden for free users exactly as before.
        if (isPro || rewardsEnabled) {
            item {
                SettingsRow(
                    icon = Icons.Filled.TableChart,
                    title = stringResource(R.string.export_to_csv),
                    subtitle = if (isPro) "For opening in Excel, Sheets, etc. — and for moving to a new phone" else rewardHint,
                    onClick = onCsvExportClick
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            item {
                SettingsRow(
                    icon = Icons.Filled.UploadFile,
                    title = stringResource(R.string.import_transactions_csv),
                    subtitle = if (isPro) "Moving phones? Import a CSV exported from this app, or a bank statement" else rewardHint,
                    onClick = onImportStatementClick
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
        item {
            SettingsRow(
                icon = if (notificationAccessGranted) Icons.Filled.NotificationsActive else Icons.Filled.Warning,
                title = stringResource(R.string.notification_access),
                subtitle = if (notificationAccessGranted) "Granted — bank/UPI alerts are being captured" else "Not granted — tap to enable in Settings",
                onClick = onEnableNotificationAccess,
                tint = if (notificationAccessGranted) BrandGreen else SemanticOrange
            )
            // "Granted" above only says the PERMISSION is on. This opens a check of
            // whether capture is actually running — see CaptureStatusDialog.
            Spacer(modifier = Modifier.height(8.dp))
            SettingsRow(
                icon = Icons.Filled.Info,
                title = stringResource(R.string.capture_status_help),
                subtitle = stringResource(R.string.bank_alerts_not_showing_up),
                onClick = { showCaptureStatus = true }
            )
            // Only shown when the UMP SDK determines this user's region
            // requires an always-available way to revisit their ad-consent
            // choice (e.g. EEA/UK) — GDPR requires consent be revocable,
            // not just gatherable once at first launch. See ยง2.23.
            if (privacyOptionsRequired) {
                Spacer(modifier = Modifier.height(8.dp))
                SettingsRow(
                    icon = Icons.Filled.PrivacyTip,
                    title = stringResource(R.string.privacy_ad_consent),
                    subtitle = stringResource(R.string.review_or_change_your_ad),
                    onClick = onShowPrivacyOptions
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            val context = LocalContext.current
            Text(stringResource(R.string.support), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
            SettingsRow(
                icon = Icons.Filled.Star,
                title = stringResource(R.string.rate_on_google_play),
                subtitle = stringResource(R.string.enjoying_the_app_a_rating),
                onClick = { AppLinks.rate(context) }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsRow(
                icon = Icons.Filled.Share,
                title = stringResource(R.string.share_with_a_friend),
                subtitle = stringResource(R.string.send_a_link_to_the),
                onClick = { AppLinks.share(context) }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsRow(
                icon = Icons.Filled.PrivacyTip,
                title = stringResource(R.string.privacy_policy),
                subtitle = stringResource(R.string.what_the_app_reads_what),
                onClick = { AppLinks.privacyPolicy(context) }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsRow(
                icon = Icons.Filled.Email,
                title = stringResource(R.string.contact_support),
                subtitle = stringResource(R.string.report_a_problem_or_suggest),
                onClick = { AppLinks.contactSupport(context) }
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Text(stringResource(R.string.danger_zone), style = MaterialTheme.typography.labelLarge, color = SemanticRed)
            Spacer(modifier = Modifier.height(8.dp))
        }
        item {
            SettingsRow(
                icon = Icons.Filled.DeleteForever,
                title = stringResource(R.string.delete_all_data),
                subtitle = stringResource(R.string.permanently_erases_all_transactions_remi),
                onClick = { showDeleteConfirm = true },
                tint = SemanticRed
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        item {
            Text(stringResource(R.string.about), style = MaterialTheme.typography.labelLarge, color = MutedText)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Expense Tracker v$versionName", style = MaterialTheme.typography.bodySmall, color = MutedText)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.your_transactions_budgets_and_reminders),
                style = MaterialTheme.typography.bodySmall, color = MutedText
            )
            if (!isPro && canRequestAds) {
                Spacer(modifier = Modifier.height(20.dp))
                BannerAdView()
            }
        }
    }

    if (showCaptureStatus) {
        CaptureStatusDialog(
            accessGranted = notificationAccessGranted,
            onOpenNotificationAccess = onEnableNotificationAccess,
            onDismiss = { showCaptureStatus = false }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_all_data_2)) },
            text = { Text(stringResource(R.string.this_permanently_erases_every_transactio)) },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirm = false; onDeleteAllData() }) {
                    Text(stringResource(R.string.delete_everything), color = SemanticRed)
                }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    tint: Color = SemanticIndigo
) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, onClick = onClick) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedText)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = SemanticGray)
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (enabled) SemanticIndigo else SemanticGray, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium, color = if (enabled) Color.Unspecified else SemanticGray)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedText)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        }
    }
}

// ---------- APP LOCK SCREEN ----------

@Composable
private fun ThemePickerDialog(current: ThemeMode, onDismiss: () -> Unit, onSelect: (ThemeMode) -> Unit) {
    val options = listOf(
        ThemeMode.SYSTEM to "System default",
        ThemeMode.LIGHT to "Light",
        ThemeMode.DARK to "Dark",
        ThemeMode.AMOLED to "AMOLED (pure black)"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.theme)) },
        text = {
            Column {
                options.forEach { (mode, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(mode) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == current, onClick = { onSelect(mode) })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun LockScreen(onUnlockClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(56.dp), tint = SemanticIndigo)
            Spacer(modifier = Modifier.height(16.dp))
            Text(stringResource(R.string.expense_tracker_is_locked), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.verify_its_you_to_view),
                style = MaterialTheme.typography.bodySmall, color = MutedText
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onUnlockClick) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.unlock))
            }
        }
    }
}

// ---------- UPGRADE TO PRO ----------

@Composable
internal fun UpgradeDialog(products: List<ProductDetails>, onDismiss: () -> Unit, onSelectProduct: (ProductDetails) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.upgrade_to_pro)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.support_development_and_unlock_adfree),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(16.dp))
                if (products.isEmpty()) {
                    Text(
                        stringResource(R.string.subscription_options_arent_available_rig),
                        style = MaterialTheme.typography.bodySmall, color = MutedText
                    )
                } else {
                    // Yearly first, and visually distinguished with a "Best
                    // Value" badge — a static callout rather than a
                    // computed percentage, since reliably parsing savings
                    // out of a locale-formatted price string (e.g. "₹999.00")
                    // back into a number is fragile across currencies and
                    // not worth the risk for a cosmetic badge.
                    val sorted = products.sortedByDescending { it.productId == BillingManager.PRODUCT_ID_YEARLY }
                    sorted.forEach { product ->
                        val offer = product.subscriptionOfferDetails?.firstOrNull()
                        val phase = offer?.pricingPhases?.pricingPhaseList?.firstOrNull()
                        val price = phase?.formattedPrice ?: "—"
                        val isYearly = product.productId == BillingManager.PRODUCT_ID_YEARLY
                        val period = if (isYearly) "per year" else "per month"

                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isYearly) BrandGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                            border = if (isYearly) BorderStroke(1.dp, BrandGreen) else null,
                            onClick = { onSelectProduct(product) }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                if (isYearly) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = BrandGreen) {
                                        Text(
                                            stringResource(R.string.best_value), color = Color.White, fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isYearly) "Yearly" else "Monthly", fontWeight = FontWeight.Medium)
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(price, fontWeight = FontWeight.SemiBold)
                                        Text(period, style = MaterialTheme.typography.labelSmall, color = MutedText)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) } }
    )
}

/**
 * Reached by tapping the Membership row once already Pro — replaces the
 * previous (bugged) behavior of reopening UpgradeDialog, which made no
 * sense for an existing subscriber. See REQUIREMENTS.md ยง12.
 *
 * Offers exactly the two things Play Billing actually supports here:
 * switching to the other plan (in-app, via BillingManager.launchPlanChangeFlow)
 * and managing/cancelling on Google Play (the only sanctioned way to
 * cancel — Play Billing has no in-app cancel API for third-party apps by
 * design).
 */
@Composable
internal fun ManageSubscriptionDialog(
    activeProductId: String?,
    products: List<ProductDetails>,
    onSwitchPlan: (ProductDetails) -> Unit,
    onManageOnPlayStore: () -> Unit,
    onDismiss: () -> Unit
) {
    val currentLabel = when (activeProductId) {
        BillingManager.PRODUCT_ID_MONTHLY -> "Monthly"
        BillingManager.PRODUCT_ID_YEARLY -> "Yearly"
        else -> "Pro"
    }
    val otherProduct = products.firstOrNull { it.productId != activeProductId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_subscription)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = SemanticGold)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("You're on the $currentLabel plan", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
                Spacer(modifier = Modifier.height(20.dp))

                if (otherProduct != null) {
                    val offer = otherProduct.subscriptionOfferDetails?.firstOrNull()
                    val price = offer?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice ?: "—"
                    val otherLabel = if (otherProduct.productId == BillingManager.PRODUCT_ID_YEARLY) "Yearly" else "Monthly"
                    OutlinedButton(onClick = { onSwitchPlan(otherProduct) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Switch to $otherLabel — $price")
                    }
                    Text(
                        stringResource(R.string.takes_effect_immediately_any_remaining),
                        style = MaterialTheme.typography.labelSmall, color = MutedText,
                        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
                    )
                }

                TextButton(onClick = onManageOnPlayStore, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.manage_or_cancel_on_google))
                }
                Text(
                    stringResource(R.string.opens_google_plays_own_subscription),
                    style = MaterialTheme.typography.labelSmall, color = MutedText,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

// ---------- CAPTURE STATUS ----------

/**
 * Answers "why aren't my bank messages showing up?" with evidence instead of a
 * guess. The permission toggle alone can't: on phones whose battery manager
 * kills background apps (Xiaomi/Redmi/POCO notably) the permission stays ON
 * while Android quietly stops delivering notifications to the app. Shows the
 * capture timestamps, a plain-language verdict from [CaptureDiagnosis], and the
 * steps that normally fix it. Only timestamps and a count are read — never any
 * message content.
 */
@Composable
private fun CaptureStatusDialog(
    accessGranted: Boolean,
    onOpenNotificationAccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val now = remember { System.currentTimeMillis() }
    val snapshot = remember { CaptureHealthStore.snapshot(context) }
    val captured = remember { ReviewPromptStore.capturedCount(context) }
    val xiaomi = remember { OemSettings.isXiaomiFamily() }
    val verdict = CaptureDiagnosis.verdict(accessGranted, snapshot.connectedAt, snapshot.lastCandidateAt, snapshot.lastCapturedAt)

    fun ago(millis: Long, never: String) = if (millis <= 0L) never else RelativeTime.ago(millis, now)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.capture_status)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    when (verdict) {
                        CaptureVerdict.ACCESS_OFF ->
                            "Notification access is off, so the app can't see your bank alerts. Turn it on with the button below."
                        CaptureVerdict.NEVER_CONNECTED ->
                            "Access is on, but your phone has not connected the app to notifications yet. This is usually a battery or autostart setting — follow the steps below, then restart your phone."
                        CaptureVerdict.NO_MESSAGES_YET ->
                            "Connected and ready, but no bank or SMS notification has reached the app yet. Make a small UPI payment, then check back here."
                        CaptureVerdict.MESSAGES_NOT_RECOGNISED ->
                            "Messages are reaching the app, but none has been recognised as a transaction yet. Your bank's message wording may not be supported — please tell us which bank."
                        CaptureVerdict.WORKING ->
                            "Working. Last transaction captured ${ago(snapshot.lastCapturedAt, "just now")}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(12.dp))
                CaptureStatusLine("Notification access", if (accessGranted) "On" else "Off")
                CaptureStatusLine("Connected to notifications", ago(snapshot.connectedAt, "not yet"))
                CaptureStatusLine("Last bank / SMS notification seen", ago(snapshot.lastCandidateAt, "none yet"))
                CaptureStatusLine("Last transaction captured", ago(snapshot.lastCapturedAt, "none yet"))
                CaptureStatusLine("Captured automatically so far", captured.toString())
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    if (xiaomi) "On Xiaomi / Redmi / POCO phones" else "If capture keeps stopping",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    if (xiaomi) {
                        "1. Turn on Autostart for Expense Tracker.\n" +
                            "2. In its App info, set Battery saver to No restrictions.\n" +
                            "3. On HyperOS, also allow Background autostart under its permissions.\n" +
                            "4. Open Recents, long-press the app card and lock it, so swiping it away doesn't stop capture.\n" +
                            "Menu names vary by version."
                    } else {
                        "1. In App info, set battery usage to Unrestricted for Expense Tracker.\n" +
                            "2. Don't force-stop the app."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.installed_from_an_apk_file),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onOpenNotificationAccess) { Text(stringResource(R.string.open_notification_access)) }
                TextButton(onClick = { OemSettings.openAppDetails(context) }) { Text(stringResource(R.string.open_app_settings_battery)) }
                if (xiaomi) {
                    TextButton(onClick = { OemSettings.openXiaomiAutostart(context) }) { Text(stringResource(R.string.open_xiaomi_autostart)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun CaptureStatusLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MutedText, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}
