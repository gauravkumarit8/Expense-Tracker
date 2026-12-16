# Expense Tracker — Requirements & Implementation Log

Living document. Every architectural decision, tradeoff, and open question
goes here as it's made — update this file in the same commit as the code
change it describes.

Last updated: 2026-09-04

---

## 1. Product Summary

An Android app that automatically detects transaction-related SMS/notifications
(bank debit/credit alerts, UPI payment confirmations) and extracts:
- Amount
- Direction (sent / received)
- Timestamp
- Counterparty (merchant/contact, best-effort)

All processing happens **on-device**. No backend server. No raw message
content is transmitted or persisted long-term.

**Platform: Android only.** iOS has no API for reading SMS or notification
content from third-party apps — this is a hard platform constraint, not a
current limitation. An iOS version would require manual entry or bank-API
(Plaid-style) integration instead, and is out of scope for now.

---

## 2. Architecture

### 2.1 Capture layer (dual path)
| Path | Mechanism | Permission | Role |
|---|---|---|---|
| Primary | `NotificationListenerService` | Special "Notification access" | Reads notification text from banking/UPI/SMS apps |
| Fallback (removed 2026-08-18) | ~~`BroadcastReceiver` on `SMS_RECEIVED`~~ | ~~`RECEIVE_SMS`, `READ_SMS`~~ | Permanently removed per Google Play policy — see ยง2.12/ยง3.5. `NotificationListenerService` is the sole capture path. |

Both paths hand off to `ParseAndStoreWorker` (WorkManager) rather than doing
work inline in the callback — keeps the OS-facing callbacks fast and lets
WorkManager handle retry/battery-Doze constraints.

Deduplication: both paths may fire for the same message. `Transaction.rawTextHash`
(SHA-256 of the original text) is checked before insert to avoid double-counting.

### 2.2 Parsing layer
- `TransactionParser` filters first (exclude OTP/promo, require transaction
  keywords), then applies a per-sender regex template loaded from
  `assets/bank_patterns.json`.
- Regex evaluation is wrapped with a 200ms hard timeout on a dedicated
  executor to prevent ReDoS (catastrophic backtracking) from a malformed or
  malicious pattern/input hanging the parser.
- Patterns are bundled as a JSON asset now; **planned** to move to a
  remotely-updatable config (Firebase Remote Config) so new bank formats can
  be added without a full app release — see Open Items.

### 2.3 Storage layer
- Room over SQLCipher (`net.zetetic:android-database-sqlcipher`), encryption
  key generated once via `SecureRandom` and stored in
  `EncryptedSharedPreferences`, whose master key lives in Android Keystore
  (hardware-backed where available).
- Only structured fields are stored (see `data/Transaction.kt`). Raw message
  text is never persisted — it exists only as a local variable during parsing
  in `ParseAndStoreWorker.doWork()` and is discarded after.
- `rawTextHash` is a one-way hash used only for dedup, not reversible to
  original content.

### 2.4 UI layer
- Jetpack Compose + Material3.
- Charts: Vico (Compose-native, lightweight) — planned, not yet wired up.

### 2.5 Background execution
- WorkManager for all deferred work — respects Doze/App Standby automatically.
- No persistent foreground service. `NotificationListenerService` is already
  a bound system service and doesn't need an additional foreground notification.

## 2.6 UI layer (updated 2026-08-16)
- Search bar (merchant/bank), direction filter chips (All/Sent/Received/Needs
  review), date-range filter chips (Today/This week/This month/All time).
- Summary cards react to the active filter set, not the full history.
- Grouped-by-day list with color-coded direction icons (see ยง Decision Log).

## 2.7 Feature Roadmap vs. Competitors

Researched against real India-market apps (Walnut/axio, Money View, ET
Money) — sourced 2026-08-16, see citations in that session.

| Feature | Status |
|---|---|
| SMS/notification auto-capture | ✅ Have it |
| Multi-bank support | ✅ Infrastructure supports it |
| Search & filter transactions | ✅ Have it (2026-08-16) |
| Sent/received summary | ✅ Have it |
| Custom categories + auto-categorization | ✅ Have it |
| Manual cash-expense entry | ✅ Have it (2026-08-18) — including edit/delete |
| Charts/spending trends | ✅ Have it (2026-08-18) — category breakdown + account balances, this-month only, custom Canvas chart |
| Budget limits per category | ✅ Have it (2026-08-18) |
| Bill/subscription reminders | ✅ Have it — now includes auto-detected recurring-merchant suggestions (2026-08-18) |
| Unusual-spend alerts | ✅ Have it (2026-08-18) — mean-based threshold per category |
| Balance tracking | ✅ Have it (2026-08-18) — parsed from message text where present, shown per account |
| Notes/tags on transactions | ✅ Have it (2026-08-16) |
| Backup & Restore (export/import) | ✅ Have it (2026-08-18) — file is unencrypted, see ยง2.10 |
| Export to CSV/PDF | ✅ CSV done (2026-08-18) — PDF still not built |
| App lock (biometric/PIN) | ✅ Have it (2026-08-20), see ยง2.16 |
| Receipt photo attachment | ❌ Not yet — lower priority |
| Bank-linked Pay Later/loans | Out of scope — lending product, not expense tracking |
| Bill splitting with friends | Out of scope for now — needs multi-user infra |

**Suggested build order** (highest user value first): categories →
manual cash entry → charts → app lock → budgets/reminders → export.

## 2.8 Categories, Notes/Tags, and Reminders (added 2026-08-16)

**Categories**: `Category` enum (`data/Category.kt`) with 9 predefined values
(Food, Groceries, Shopping, Bills, Transfer, Entertainment, Travel, Health,
Other). `Categorizer` (`parser/Categorizer.kt`) auto-assigns a category at
insert time via keyword matching against the merchant name first, then the
raw message text — no ML, no network call, consistent with the project's
lightweight/on-device/explainable design goals. Users can override via the
transaction detail dialog; manual overrides are never re-auto-categorized.

**Notes/Tags**: `Transaction` gained `note: String?` and `tags: String?`
(comma-separated) columns, user-entered only via the detail dialog (tap any
transaction row). Search now also matches against notes and tags, not just
merchant/bank.

**Reminders**: new `Reminder` entity/table (title, optional amount,
dueDayOfMonth, notes). A daily `ReminderCheckWorker` (WorkManager periodic
work, `ExistingPeriodicWorkPolicy.KEEP`) compares today's date against each
reminder's due day and fires a local notification via
`ReminderNotificationHelper`, guarded against duplicate same-month firing via
`lastNotifiedYearMonth`. Requires `POST_NOTIFICATIONS` permission on Android
13+, requested at runtime the first time the Reminders screen is opened.
Reminders are purely local/manual right now — no auto-detection of
recurring merchants yet (see Open Items).

**Schema note**: this added a new table and new columns to `transactions`,
bumping `AppDatabase` from version 1 to 2. Since `fallbackToDestructiveMigration()`
is still in place, this wipes existing local data on upgrade — acceptable at
this dev stage, but **must be replaced with a real `Migration` before any
release build**, or every user's transaction history would be deleted on
app update. Tracked in Open Items.

## 2.9 Filters, Sorting, Charts, Budgets, Manual Entry (added 2026-08-18)

**Navigation**: switched from a single bell-icon toggle to a proper
`NavigationBar` with 4 tabs (Transactions, Charts, Budgets, Reminders).
`allTransactions` is now collected once at the top level in `MainActivity`
and passed down to each screen, rather than each screen collecting
independently.

**Sorting**: `SortOption` (Newest/Oldest/Amount high/Amount low) applied
after filtering. Amount-sorted views render as a flat list instead of
day-grouped, since grouping by day doesn't make sense once chronological
order is broken.

**Tappable summary cards**: the Sent/Received stat cards in the summary
header now double as direction filters (tap to toggle), in addition to the
existing filter chip row — both control the same `directionFilter` state.

**Custom date range**: `DateFilter.CUSTOM` + a `DateRangeDialog` using two
Material3 `DatePicker` components (From/To, switched via a small toggle
inside the dialog). Reachable both via a dedicated button next to the sort
menu and via a chip in the date filter row.

**Charts**: deliberately NOT built on the Vico dependency that's been sitting
unused in `build.gradle` since the project started — wiring up an unfamiliar
chart library's exact API blind risked another multi-round dependency
debugging cycle (see the `kotlinx-serialization` plugin saga in the Decision
Log). Instead, `ChartsScreen` is a simple category-spend breakdown rendered
with Compose's own `Canvas`, fully within our control. Currently fixed to
"this month" — no month picker yet (see Open Items). The Vico dependency
is still in `build.gradle`, unused — candidate for removal if we don't end
up needing real chart types (line/pie) later.

**Budgets**: new `Budget` entity/table (one row per category, `monthlyLimit`).
`BudgetsScreen` shows all 9 categories with current-month spend vs. limit,
a color-coded progress bar (green <70%, orange 70–100%, red >100%), and an
over-budget warning. Tap any category to set/edit/remove its limit.

**Manual cash entry**: the `+` FAB on the Transactions tab (previously used
for nothing) now opens `ManualEntryDialog` — amount, direction, merchant,
category, optional note. Inserted with `bankOrSource = "Cash"` and a random
`rawTextHash` (since there's no real message to hash/dedupe against) so it's
visually distinguishable from auto-captured transactions and never
collides with real dedup hashes.

**Schema**: this bumped `AppDatabase` to version 3 with a real
`Migration(2, 3)` (adds the `budgets` table) — existing data is preserved,
consistent with the fix from the previous session.

## 2.10 Backup & Restore (added 2026-08-18)

`BackupPayload` (`backup/BackupPayload.kt`) is a `@Serializable` snapshot of
all `transactions`, `reminders`, and `budgets`, exported/imported as JSON
via Android's Storage Access Framework (`ActivityResultContracts.CreateDocument`
/ `OpenDocument`) — no storage permission needed, the user picks the exact
file location through the system picker.

**Export**: reads all three tables once (`getAllOnce()`, added to each DAO
alongside the existing reactive `getAll(): Flow<...>`), serializes to
pretty-printed JSON, writes to the user-chosen `content://` URI.

**Restore**: reads the chosen file, deserializes, then **fully wipes**
all three tables (`deleteAll()`, newly added to `TransactionDao` and
`BudgetDao`; already existed on `ReminderDao`) before re-inserting
everything from the backup. This is a deliberate full-replace design, not a
merge — simpler and far less error-prone than trying to reconcile
auto-incrementing IDs between two datasets. A confirmation dialog
("Replace everything") gates this since it's destructive and irreversible.

**Known tradeoff — the export file is NOT encrypted.** Unlike the on-device
SQLCipher database, the exported JSON is plain text once it leaves the app.
The UI shows an explicit warning ("save it somewhere private, not a
publicly shared folder") rather than silently exporting unprotected
financial data. Properly encrypting the export (e.g. passphrase-derived
AES-GCM) is tracked as an Open Item — deliberately deferred rather than
blocking a working backup/restore feature on crypto work, but should be
addressed before recommending this as the primary backup method to anyone
other than the developer during active testing.

This directly addresses the data-loss incidents from earlier sessions
(uninstall wiping app storage, and the pre-fix destructive schema
migrations) — export before anything risky, restore anytime after,
independent of `adb install -r` or migration correctness.

## 2.11 Manual Entry Delete/Edit, Recurring Detection, Balance Tracking, Unusual-Spend Alerts (added 2026-08-18)

**Manual entry delete/edit**: `TransactionDao.delete(id)` added. Tapping any
transaction opens `TransactionDetailDialog`, which now detects
`bankOrSource == "Cash"` (the marker used for manually-added transactions)
and shows full editable fields — amount, direction, merchant — in addition
to category/note/tags. Auto-captured (real bank/UPI) transactions only
expose category/note/tags editing; amount/direction/merchant stay tied to
what the actual message said, preserving audit integrity for real bank
data. A red "Delete transaction" button with a confirmation step is
available on both types.

**Balance tracking**: `Transaction.balanceAfter: Double?` (new column,
`MIGRATION_3_4`) is populated by a bank-agnostic regex in
`TransactionParser` (`avl\.?\s*bal\.?...`) verified against real ECS and
Slice message samples. Applied to every message regardless of which bank
pattern matched, since the "Avl Bal"/"Avl. Bal." convention is common
across banks rather than being bank-specific. The Charts screen shows an
"Account balances" section — latest known balance per `bankOrSource`,
computed client-side from whichever transaction most recently included a
parsed balance (no separate accounts table).

**Recurring transaction detection**: `RecurringDetector` groups SENT,
non-`needsReview` transactions by merchant (trimmed, lowercased), and
flags any merchant appearing in 2+ distinct calendar months with amounts
within 15% of their average as a candidate reminder. Suggests the most
common day-of-month as the due day. Excludes merchants that already have a
matching `Reminder` title, or that the user has dismissed
(`DismissedSuggestionsStore`, plain SharedPreferences rather than a new
Room table/migration — merchant names here are already visible elsewhere
in the unencrypted UI, so this isn't a new privacy exposure). Surfaced as
a "Suggested" section at the top of the Reminders screen with Add/Dismiss
actions per suggestion.

**Unusual-spend alerts**: `UnusualSpendDetector.checkAndNotify()` runs
after every successful insert (both `ParseAndStoreWorker` for auto-captured
transactions and the manual-entry save path), comparing the new
transaction's amount against the historical mean for its category. Fires a
local notification (`UnusualSpendNotificationHelper`, its own notification
channel) if the amount is ≥2.5× the category average AND at least 3 prior
transactions exist in that category — the minimum-history gate avoids
false positives on a category's very first transaction, where any amount
would otherwise look "unusual" relative to a zero/undefined baseline.
Mean-based threshold, no ML — consistent with the project's
lightweight/explainable design philosophy throughout.

## 2.15 Cross-Source Duplicate Detection (added 2026-08-20)

**Problem**: real screenshots showed the same real-world payment appearing
twice — once via a payment app's own notification (e.g. GPay's
`"X paid you ₹Y"`, captured because `com.google.android.apps.nbu.paisa.user`
is in `NotificationCaptureService`'s listened-package whitelist) and once
via the bank's own SMS alert relayed through the default messaging app.
These have entirely different raw text, so `TransactionDao.existsByHash`
(which only catches the *same* notification being redelivered verbatim)
never flagged them as related.

**Alternative considered and rejected**: stop listening to
GPay/PhonePe/Paytm's own notifications entirely, relying solely on the
SMS-relay path (which has been the fully-validated capture mechanism
throughout this project). Rejected because some UPI activity — wallet-only
or wallet-funded payments — may not always generate a bank SMS if no bank
account was directly touched, so this would have traded a duplicate-data
problem for a missing-data problem.

**Fix implemented**: `DuplicateDetector.isLikelyDuplicate()`, called from
`ParseAndStoreWorker` right before insert (after the existing exact-hash
check passes). Flags a new transaction as a likely duplicate only if an
existing one matches on: same direction, same amount (exact — UPI amounts
don't round), a **different** `bankOrSource`, and within a **90-second**
window. All three conditions together, deliberately narrow to avoid
false-positiving on genuinely separate transactions that happen to share
an amount — e.g. two separate ₹100 purchases would both come from the same
bank SMS source, so they correctly stay as two rows. Manual ("Cash")
entries are excluded from this check entirely, in both directions (a
manual entry is never suppressed as a "duplicate," and never used to
suppress an unrelated auto-capture).

**Not addressed by this fix**: if the *first*-arriving side of a genuine
cross-source duplicate has already been auto-categorized, tagged, or
edited by the user before the second (now-suppressed) copy would have
arrived, no reconciliation happens — the first one simply stays as the
sole record, which is the intended behavior.

**AMENDED 2026-09-02 — race condition found and fixed**: despite the
matching logic above, real screenshots this session showed cross-source
duplicates *still* landing in the DB. Root cause was not the matching
criteria (which were already order-independent — the check looks for
*any* existing row with a different `bankOrSource`, not specifically
"the SMS one" or "the UPI one"). It was a **check-then-insert race**:
`ParseAndStoreWorker` called `dao.existsByHash(...)`, then
`dao.getAllOnce().filter{...}` + `DuplicateDetector.isLikelyDuplicate()`,
then `dao.insert(...)` as separate suspend calls. When the bank-SMS
notification and the UPI-app notification for the same real payment
arrive within milliseconds of each other, WorkManager can run both
workers concurrently — both see "no duplicate yet" (because neither has
inserted), and both insert.

**Fix**: collapsed the check and the insert into one `@Transaction` DAO
method, `TransactionDao.insertIfNotDuplicate()`, returning a new sealed
`InsertOutcome` (`Inserted` / `ExactDuplicateSkipped` /
`CrossSourceDuplicateSkipped`). Room routes `@Transaction` suspend
functions through its internal transaction executor, which serializes
concurrent callers against the same database — so two workers racing on
this call can no longer both pass the check before either commits, no
matter which side (bank SMS vs. UPI app notification) happens to arrive
first. `ParseAndStoreWorker.doWork()` now calls this single method
instead of the old three-call sequence. Also added
`TransactionDao.getNearTimestamp()`, a narrow ±window query, replacing
the previous `getAllOnce().filter{...}` full-table scan for this check.

## 2.16 App Lock (added 2026-08-20)

Biometric/PIN app lock via `androidx.biometric.BiometricPrompt`, requiring
`MainActivity` to extend `FragmentActivity` instead of `ComponentActivity`
(added `androidx.fragment:fragment-ktx` dependency — `androidx.biometric`
itself was already present in `build.gradle` from the original scaffold,
unused until now).

**`AppLockManager`**: SharedPreferences-backed enabled/disabled flag, plus
`canUseAppLock()` checking `BiometricManager.canAuthenticate(BIOMETRIC_WEAK
or DEVICE_CREDENTIAL)` — the Settings toggle is disabled entirely if the
device has neither biometric enrollment nor any screen lock configured,
since the app cannot enforce a lock without *some* underlying device
security to delegate to.

**`BiometricAuthHelper`**: wraps `BiometricPrompt` with
`BIOMETRIC_WEAK | DEVICE_CREDENTIAL` as allowed authenticators — biometric
first, with the device PIN/pattern/password as the system's own automatic
fallback. `setNegativeButtonText()` is deliberately never called, since
it's incompatible with `DEVICE_CREDENTIAL` (throws if both are set — the
system supplies its own "use PIN" affordance instead).

**Lock/unlock flow in `MainActivity`**: `isUnlocked` state resets to
`false` every time the Composable leaves `STARTED` (via
`LifecycleStartEffect`'s `onStopOrDispose`) whenever app lock is enabled —
covers both backgrounding and process death/recreation, so a lost/stolen
unlocked phone doesn't stay exposed after switching apps and back. Top bar
actions, bottom nav, and FAB are all conditionally hidden while locked
(`isLocked = appLockEnabled && !isUnlocked`), alongside the existing
`showSettings` gating, so no navigation hints or screen titles leak before
unlocking. Enabling the toggle in Settings requires a successful
authentication first (`onAppLockToggle` triggers `BiometricAuthHelper`
before persisting `enabled = true`) to prevent accidentally locking
yourself out with a fat-fingered toggle tap; disabling requires no
re-auth (a deliberate simplicity tradeoff — see Open Items for the
alternative of requiring auth to disable too).

## 2.13 Settings Screen (added 2026-08-18)

Replaced the top-bar cloud-sync icon with a gear icon opening a dedicated
full-screen `SettingsScreen` (overlay via a `showSettings` boolean state,
not a bottom-nav tab — it's not a frequently-visited main section like the
other four). Contains: **Backup & Restore** (relocated from its previous
standalone top-bar entry point, same dialog/logic, no functional change);
**Notification access status** (green "Granted" / orange "Not granted" with
tap-to-fix, reusing `NotificationAccessHelper`); a **Danger zone** with
**Delete all data** (red, requires confirmation, explicitly suggests
exporting a backup first); and an **About** section showing the real app
version (`PackageManager.getPackageInfo`) and a one-line on-device-only
reminder. System/gesture back is wired via `BackHandler` to close Settings
rather than exit the app.

## 2.14 Needs-Review Workflow & CSV Export (added 2026-08-18)

**Needs-Review workflow**: `TransactionDetailDialog` now treats any
`needsReview == true` transaction as fully editable (amount, direction,
merchant), not just manual/Cash entries — that's precisely the case where
the parser's guess needs a human correction, unlike a confidently-parsed
real bank message where those fields should stay tied to what the bank
actually reported. Saving always clears `needsReview` to `false`, whether
or not the user changed anything — opening and confirming the dialog is
itself the "I've looked at this" signal. A `NeedsReviewBanner` surfaces on
the Transactions screen whenever `needsReview` count > 0 and the Needs
Review filter isn't already active, tapping it applies that filter
directly (reusing the existing filter infrastructure rather than building
a separate queue screen).

**CSV export**: `CsvExporter` (`backup/CsvExporter.kt`) is a distinct
export path from the JSON `BackupPayload` — CSV is for opening in
Excel/Sheets for the user's own analysis, explicitly not meant to be
re-imported (drops reminders/budgets, flattens category to its enum name).
Proper CSV field escaping (quotes fields containing commas/quotes/newlines,
doubles internal quotes). Added as its own row in Settings, separate from
Backup & Restore, with a subtitle clarifying the distinction so users don't
confuse the two export formats' purposes.

## 2.12 SMS Permissions Permanently Removed (2026-08-18)

Per Google's SMS and Call Log Permissions policy (confirmed via web search
during this session — see Decision Log): apps that are not the user's
default SMS/Phone/Assistant handler may not declare `RECEIVE_SMS`/`READ_SMS`
at all, and **even inert/commented manifest declarations are flagged**
during review. The previous "Dev Mode: SMS Fallback Disabled" state
(commented-out permissions + commented-out `<receiver>` block, kept for
potential future re-enabling) has been **permanently removed**, not just
commented: both manifest lines and `SmsReceiver.kt` are deleted outright.

`NotificationListenerService` (`NotificationCaptureService`) is now
documented as the sole, sufficient capture path — validated across 7+ real
bank/UPI message formats (Kotak, HDFC, Slice ×2, Central Bank of India)
over the course of this project, so this removal costs no real-world
functionality. Do not re-add SMS permissions or a SmsReceiver for a
Play-Store-distributed build; if OEM-specific notification-delivery gaps
are ever found in the field, the correct fix is improving notification
capture robustness (e.g. battery-optimization exemption prompts,
autostart guidance), not falling back to SMS permissions the app cannot
legitimately declare.

---

## 2.19 Monthly Scoping & History (added 2026-09-02)

**Problem**: the Transactions (home) tab showed every transaction ever
captured, all-time, with search/filter/sort chrome permanently docked at
the top. As real usage accumulates this is a poor default (users care
about "this month," not the full history at a glance) and it also crowded
out room for the banner ad.

**Fix**: `TransactionsScreen` now scopes to the **current calendar month**
by default, filtering the existing `allTransactions` list via a new
`MonthRange` helper (`util/MonthRange.kt`). Deliberately built on
`java.util.Calendar`, not `java.time.YearMonth` — minSdk is 24 with no
core library desugaring configured in `app/build.gradle`, so `java.time`
isn't safely available on every supported device; this also matches the
`Calendar`-based logic already in `MainActivity.filterTransactions()`.

A "See all months" row opens the new **`MonthlyHistoryScreen`** (a
full-screen overlay reached from the home tab, mirroring the existing
`showSettings` overlay pattern rather than adding a 6th bottom-nav tab).
It has a prev/next month stepper plus a tap-to-open month/year picker
dialog, and a **Month vs. Year** toggle controlling whether the summary
totals shown are scoped to just the selected month or its whole calendar
year — the transaction list underneath always shows the selected month's
transactions either way. The Month/Year preference is persisted via a new
`SummaryPeriodStore` (plain `SharedPreferences`), matching the existing
pattern for single, low-stakes UI preferences (see the 2026-08-18
`DismissedSuggestionsStore` decision).

**No schema change** — this is filtering over data already loaded via the
existing `transactionDao.getAll()` Flow collected once in `MainActivity`;
no new Room query, column, or migration was needed.

**Deferred, not done**: no `CREATE INDEX` on `transactions.timestampMillis`
has been added. Not needed yet since filtering happens client-side over
data already in memory, but if a future change moves this to a DB-level
range query (e.g. for scale), that query would want the index. Also
deferred: `ChartsScreen` (§2.9) still has its own separate "this month
only, no picker" limitation — it does not yet share `MonthlyHistoryScreen`'s
month-selection state, so the app currently has two independent places a
user might expect a month picker. Worth unifying later.

## 2.20 Navigation Restructure — Search/Review Tab, Net Summary (added 2026-09-02)

**Problem**: the search bar, filter chips, sort menu, and
`NeedsReviewBanner` (§2.14) all lived permanently at the top of the
Transactions screen, leaving no guaranteed space for the banner ad
without it competing for room depending on scroll position and which
sub-state (empty / no-results / populated) was showing.

**Fix**: the bottom `NavigationBar` gained a 5th tab, **Search**. All of
the search bar, filter chip row, sort menu, custom date-range dialog, and
the needs-review banner moved off the Transactions tab entirely into a
new `SearchReviewScreen` — reached via this tab, rather than always-docked
at the top of the home screen. Unlike the now month-scoped home screen,
`SearchReviewScreen` searches/filters across the **full** transaction
history, since "search" implies more than just the current month.

**Badge**: the Search tab's icon shows a Material3 `Badge` (error color,
count text) sized to the number of `needsReview == true` transactions —
the same count the old always-visible banner showed — via `BadgedBox`.
Omitted entirely when the count is 0.

**Net effect on the Transactions tab**: it now opens with the banner ad
at the top (guaranteed space, no longer competing with search chrome),
then a new `NetSummaryCard` (see below), then the day-grouped,
current-month-only list.

**Net summary card**: `NetSummaryCard` shows Sent, Received, and Net
(received − sent) for whichever period is currently in scope — this
month, on the home tab; the selected month or year, on
`MonthlyHistoryScreen`. The net figure renders in green when ≥ 0 and red
when negative, using flat semantic hex values (`#2E7D32` / `#D32F2F`)
consistent with the green/orange/red already used for budget progress
bars (§2.9). Deliberately non-interactive here — the old always-visible
StatCards doubled as direction-filter toggles, but that behavior now
belongs on `SearchReviewScreen`, where filtering is actually meaningful;
duplicating it on the home tab's read-only summary would be confusing.

**AMENDED 2026-09-03**: the previous paragraph's reasoning was wrong on
testing. Real usage showed two regressions from this session's changes:
(1) the tap-to-filter behavior was a workflow people actually relied on,
not redundant with the Search tab — restored as a **local** Sent/Received
toggle on both `TransactionsScreen` and `MonthlyHistoryScreen` (separate
state from `SearchReviewScreen`'s own filter; this one never exposes
NEEDS_REVIEW, only ALL/SENT/RECEIVED, and doesn't persist as a saved
search). (2) `NetSummaryCard` also moved to a **single row** (Net, Sent,
Received side by side) instead of Net on its own row above a second
Sent/Received row, per direct feedback. Additionally, restored a second
`BannerAdView()` at the **bottom** of `TransactionsScreen` alongside the
top one — moving the ad to the top for space was correct, but removing
the bottom placement entirely wasn't asked for, and the shorter
month-scoped list comfortably fits both now.

**AMENDED AGAIN 2026-09-03 — Search reworked from a nav tab into an
overlay**: the 5th-tab design above (this section's original "Fix")
turned out to be the wrong shape for search. A bottom-nav tab is a
*destination* — selecting it replaces whatever was on screen, including
the current-month Transactions list, which people expect to still be
there when they're done searching. Search is inherently a transient
action, not a place to live.

**New design**: `Screen` reverted to 4 entries (`TRANSACTIONS`, `CHARTS`,
`BUDGETS`, `REMINDERS`) — no bottom-nav Search tab. A **Search icon moved
to the top app bar**, next to the existing Settings gear icon, visible on
every main screen. Tapping it sets a new `showSearch` boolean and renders
`SearchReviewScreen` as a **full-screen overlay** — the same pattern
already used for `showSettings` and `showMonthlyHistory` — with a back
arrow (and system/gesture back, via `BackHandler`) closing it back to
whichever screen (Transactions, Charts, Budgets, or Reminders) was
showing underneath, unchanged. The needs-review `Badge` moved from the
nav-bar icon to this top-bar icon, same count, same visual treatment.

This also incidentally un-crowds the bottom `NavigationBar` back to 4
items instead of 5, and matches a more common mobile pattern (search as a
top-bar action that expands over content, e.g. Gmail/YouTube) rather than
search as a permanent tab.

## 2.21 Pro-Gating Extended to Backup & Restore + CSV Export (added 2026-09-02)

**Note on doc state**: this section references `isPro` / `requirePro{}` /
`BannerAdView` / subscription concepts that are already present in
`MainActivity.kt` (Play Billing integration), but this file does not yet
have the §2.17/§2.18 sections documenting that work — REQUIREMENTS.md is
currently behind the actual code here. That documentation gap predates
this session's changes and should be backfilled separately from whichever
session first added Play Billing/AdMob, rather than reconstructed
secondhand here.

**Change made this session**: `Backup & Restore` and `Export to CSV` rows
in `SettingsScreen` are now wrapped in `if (isPro) { ... }` and fully
hidden for free-tier users, rather than always visible with CSV export as
the sole previously-gated example. `requirePro { }` remains wired to both
click handlers as a defensive fallback in case either is ever reached
another way (e.g. a future deep link), even though the primary gate is
now visibility itself.

**Tradeoff, not yet resolved**: hiding entirely (rather than showing a
grayed-out row with an upgrade prompt) was implemented per explicit
product direction this session. It trades away a conversion-nudge
surface for simplicity. Worth reconsidering before real launch — see
Open Items.

## 2.22 First-Launch Onboarding / Disclosure Flow (added 2026-09-04)

**Why now**: this was the first Open Item on the list ("Onboarding flow:
explain permissions before requesting them...") and became a hard
prerequisite once Play Store submission entered scope — Google Play's
User Data policy requires **prominent in-app disclosure and affirmative
consent** before an app accesses sensitive data sources like notification
content, separate from (and in addition to) the Data Safety form and
Privacy Policy, which describe the same thing but don't substitute for an
actual in-app explanation shown to the user.

**Implementation**: `OnboardingScreen` (`MainActivity.kt`), a fixed
3-page flow — no pager library dependency, just a `page: OnboardingPage`
enum and manual Next buttons, consistent with the project's general
"avoid unfamiliar library APIs when plain Compose does the job" approach
(see the Vico/Canvas-chart decision).

1. **Welcome** — what the app does, in plain language (reads bank/UPI
   alerts, logs them automatically).
2. **Transparency** — the actual disclosure content: what's read (only
   banking/UPI/messaging notifications), what's extracted (amount,
   direction, date, merchant — nothing else), what's discarded (the raw
   notification text, immediately), what's never done (no upload, no
   server, no SMS permission).
3. **Grant Notification Access** — the actual permission ask, via
   `NotificationAccessHelper.settingsIntent()` (unchanged, pre-existing).
   Also offers a secondary "Also check battery settings" button (see
   below) and a **"Skip for now" path that is never a dead end** — the
   app must remain usable via manual entry without this permission, both
   as a matter of policy and because forcing the permission would be a
   worse experience than the `OnboardingBanner` reminder it falls back to.

**Gating**: tracked by a new `OnboardingStore` (plain `SharedPreferences`,
same pattern as `SummaryPeriodStore`/`DismissedSuggestionsStore`) — one
boolean, "has completed onboarding," checked in `MainActivity.onCreate`
before the normal `Scaffold` renders at all. Deliberately tracks *having
seen the explanation*, not *having granted the permission* — a user who
taps "Skip for now" has still completed onboarding and won't be forced
through the full 3-page flow again on next launch; the existing
`OnboardingBanner` on the Transactions screen (§2.6) already handles
follow-up reminders for anyone who skipped.

**Battery settings button — deliberately NOT a direct exemption request**:
the "Also check battery settings" button on page 3 opens the app's system
"App info" screen (`Settings.ACTION_APPLICATION_DETAILS_SETTINGS`) via a
new `BatteryOptimizationHelper`, rather than firing
`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (the direct "exempt this app"
system dialog). That intent requires declaring the
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permission in the manifest, which
is itself a Play Console-restricted permission needing a core-functionality
justification (similar to exact alarms) — and battery exemption is a
reliability nice-to-have for background capture, not something the app is
broken without, so it doesn't clear that bar. Opening the plain App Info
screen needs no manifest permission and no Play declaration at all, and
still gets a motivated user to the same underlying OS setting in one more
tap.

**Not done**: OEM-specific ("allow autostart" on MIUI/ColorOS/etc.)
guidance is still a separate, unaddressed Open Item — this onboarding flow
covers the stock-Android permission asks only.

## 2.23 UMP Consent Gathering for Ads (added 2026-09-04)

**Why**: Google's EU User Consent Policy has required a certified Consent
Management Platform (Google's own UMP SDK, in this case) since January 16,
2024 for any app serving Google ads to EEA/UK/regulated-US-state users.
This isn't tied to AdMob account tier or app category — it applies the
moment the app might show a real ad to a user in those regions, and is
separate from (in addition to) the Data Safety form, which only *discloses*
data collection rather than gathering consent for it. Flagged as a real gap
in ยง10.2 of this doc's research; implemented this session before real ads
go live.

**New `ads/ConsentManager.kt`** wraps the UMP SDK
(`com.google.android.ump:user-messaging-platform:4.0.0`, a standalone
Gradle dependency — not bundled in `play-services-ads` despite both being
Google ad libraries):

- `gatherConsent(activity, onCanRequestAdsChanged)` — calls
  `requestConsentInfoUpdate()`, then `loadAndShowConsentFormIfRequired()`
  if a form is actually needed for this user's region, then initializes
  the Mobile Ads SDK exactly once, only after `canRequestAds()` is true.
  A UMP network failure falls back to whatever consent status is cached
  from a prior session rather than blocking the app indefinitely.
- `isPrivacyOptionsRequired()` / `showPrivacyOptionsForm()` — GDPR requires
  consent be *revocable*, not just gatherable once at first launch, so an
  always-available entry point is required for users in regions where this
  applies.

**Moved: `MobileAds.initialize()` out of `ExpenseTrackerApp.onCreate`**,
where it previously ran unconditionally, into `ConsentManager`, called
from `MainActivity.onCreate`. This wasn't optional refactoring —
`requestConsentInfoUpdate()` requires an `Activity`, not just an
Application `Context`, so the consent-gathering step could never have
lived in the `Application` class to begin with.

**New `MainActivity` state**: `canRequestAds` and `privacyOptionsRequired`,
both plain `by mutableStateOf(false)` properties on the Activity (not
declared inside `setContent`) — `ConsentManager`'s callback fires
asynchronously, independent of any single composition, so it needs a
stable place to write to that Compose will still observe correctly.

**All three `BannerAdView()` call sites** (top and bottom of
`TransactionsScreen`, and the one in `SettingsScreen`) gated on
`!isPro && canRequestAds` instead of just `!isPro` — no ad request, real
or test, fires before consent is resolved where required.

**New Settings row**: "Privacy & Ad Consent," shown only when
`privacyOptionsRequired` is true, re-opens the consent form via
`showPrivacyOptionsForm()` and re-resolves `canRequestAds` afterward in
case the user changed their choice.

**Debug testing support, gated behind `BuildConfig.DEBUG`**: a commented
template for `ConsentDebugSettings` (test device hash + forced EEA
geography) is included inline in `ConsentManager.gatherConsent()` with
instructions for finding your own device's test hash via logcat — never
active in a release build.

**Not verified by compiling** — same sandbox limitation as everything
else this project has been built under this way. This integration is
based on current Google documentation (fetched live this session, not
recalled from training data) rather than guessed API shapes, but a real
build/device test is still necessary before trusting it — the UMP SDK's
consent form only actually renders for a user whose device/region
triggers it, so a passing debug build without a forced EEA geography
won't visibly prove much on its own.

---

## 3. Security & Privacy (see prior design discussion — this is the source of truth)

1. **Encryption at rest**: SQLCipher DB, Keystore-backed passphrase, never hardcoded/logged.
2. **Data minimization**: raw SMS/notification text discarded immediately after parsing; only structured fields persisted.
3. **No network transmission**: app currently has no `INTERNET` permission at all. `network_security_config.xml` blocks cleartext by default in case this changes.
4. **Permission discipline**: only notification-listener access, `POST_NOTIFICATIONS`, and battery-optimization-exemption request. No SMS, contacts, location, or storage permissions — see ยง2.12 for why SMS permissions were permanently removed.
5. **Backup exclusion**: `allowBackup="false"` + `data_extraction_rules.xml` explicitly excludes the DB file even if backup is ever re-enabled.
6. **ReDoS safety**: all regex evaluation wrapped in a timeout (see ยง2.2).
7. **App-level lock**: biometric/PIN lock via `BiometricPrompt` — **planned, not yet implemented** (see Open Items).
8. **Transparency**: in-app "what we read / what we store" disclosure screen and a delete-all-data action — **planned, not yet implemented**.

---

## 3.5 SMS Permissions: Permanently Removed (superseded 2026-08-18)

**Status: `RECEIVE_SMS`/`READ_SMS` and `SmsReceiver` are permanently
removed from this project — not disabled, not commented out, deleted.**
See ยง2.12 for the full reasoning (Google Play policy) and history. This
section is kept for context on the dev-mode workaround this permanently
replaces.

**Original context (now historical)**: earlier in development, these were
temporarily commented out because Google Play Protect blocked sideloaded
APK installs requesting this permission pair during local testing. That
was always going to need revisiting before any real submission — the
policy research in ยง2.12 confirmed the correct resolution is permanent
removal, not re-enabling for a signed build as originally planned.

**What still works**: the entire primary capture path —
`NotificationCaptureService` → `ParseAndStoreWorker` → encrypted Room DB →
UI — is unaffected and has been the sole capture mechanism validated
against every real message sample collected in this project.



Run once per Codespace:
```bash
chmod +x setup-codespace.sh
./setup-codespace.sh
source ~/.bashrc
```

Manual equivalent, if you'd rather run it step by step:
```bash
# 1. JDK 17
sudo apt-get update -y
sudo apt-get install -y openjdk-17-jdk unzip

# 2. Android SDK command-line tools
export ANDROID_HOME="$HOME/android-sdk"
mkdir -p "$ANDROID_HOME/cmdline-tools"
cd "$ANDROID_HOME/cmdline-tools"
curl -o cmdline-tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q cmdline-tools.zip
mv cmdline-tools latest && rm cmdline-tools.zip

# 3. Env vars (add to ~/.bashrc to persist across Codespace restarts)
export PATH="$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools"

# 4. Licenses + platform/build-tools
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"
```

### Preserving local data across reinstalls (added 2026-08-16)
Use `adb install -r app-debug.apk` to update the app in place, **not**
`adb uninstall` + `adb install`. Uninstalling always wipes app-private
storage (including the encrypted transaction DB) regardless of any
migration logic — this is standard Android behavior, not something the app
can override, since `allowBackup="false"` is intentional (see ยง3 Security).
As of the 2026-08-16 migration fix (ยง8 Decision Log), schema updates via
`-r` reinstall now preserve existing data; only a full uninstall wipes it.


```bash
# From project root (where settings.gradle lives)
chmod +x gradlew        # first time only, after gradle wrapper is generated — see note below
./gradlew assembleDebug             # build debug APK
./gradlew installDebug              # install to connected device/emulator
./gradlew test                      # unit tests
./gradlew connectedAndroidTest      # instrumented tests (needs device/emulator)
./gradlew lint                      # static analysis
./gradlew bundleRelease             # to create aab file to upload on play store
```

> **Note on the Gradle wrapper**: this scaffold does not include the
> `gradle-wrapper.jar` binary (binary files aren't hand-written). Generate it
> once inside the Codespace with a locally installed Gradle:
> ```bash
> sdk install gradle 8.5   # or: sudo apt-get install -y gradle
> gradle wrapper --gradle-version 8.5
> ```
> After that, commit `gradlew`, `gradlew.bat`, and `gradle/wrapper/*` to the
> repo — future clones/Codespaces won't need Gradle pre-installed at all.

### Running on a device from Codespaces
Codespaces has no physical device or emulator by default. Two options:
1. **scrcpy/ADB over Wi-Fi** to a real Android phone on the same network as
   a port-forwarded Codespace — fiddly, not recommended as primary workflow.
2. **Build the APK in Codespaces (`assembleDebug`), download the `.apk`
   artifact, and sideload/install locally** on your own machine or phone —
   simplest reliable workflow for this project. The APK will be at
   `app/build/outputs/apk/debug/app-debug.apk` after a successful build.

### GitHub repo setup commands
```bash
git init
git add .
git commit -m "Initial scaffold: manifest, encrypted Room DB, notification listener, SMS fallback, regex parser, WorkManager pipeline"
gh repo create expense-tracker --private --source=. --remote=origin
git push -u origin main
```

---

## 5. Dependency Manifest (why each one is here)

| Dependency | Purpose | Weight note |
|---|---|---|
| androidx.compose (BOM 2024.02.00) | UI | ~1-2MB over classic Views, worth it |
| androidx.room + kapt compiler | Local DB ORM | standard |
| net.zetetic:android-database-sqlcipher | DB encryption | required for financial data at rest |
| androidx.security:security-crypto | EncryptedSharedPreferences, Keystore | required for key storage |
| androidx.work:work-runtime-ktx | Background job scheduling | battery-aware, avoids raw Service |
| androidx.biometric | App lock | planned |
| kotlinx-serialization-json | Parsing `bank_patterns.json` | small, no reflection needed |
| com.patrykandpatrick.vico:compose-m3 | Charts | chosen over MPAndroidChart for Compose-native + smaller footprint |

No Firebase, no analytics SDK, no crash reporter yet — deliberate, to keep
the "no network access, no data leaves device" story literally true until a
feature actually needs otherwise (see Open Items re: Remote Config).

---

## 6. Bank/UPI SMS Pattern Library

Location: `app/src/main/assets/bank_patterns.json`

Currently covers (India-focused, since that's the target market implied by
sender-ID format assumptions like `HDFCBK`, `ICICIB`, `SBIINB`):

| Bank | Status | Source |
|---|---|---|
| Kotak (`KOTAKB`) | **Verified** — both directions confirmed against real messages on the dev's own phone | Live capture, 2026-08-16 |
| HDFC (`HDFCBK`) | **Verified** — both directions confirmed against real messages | Live capture, 2026-08-16. Multi-line debit format required the DOTALL fix (ยง8). |
| Slice (`SLCBNK`) | **Verified** — both directions confirmed. Slice uses at least two different debit message formats (`"Rs.X sent from..."` and `"UPI payment of Rs.X ... is successful"`), only the latter required the `"payment"` keyword fix (ยง8) | Live capture, 2026-08-16 |
| Central Bank of India | **Verified** — credited side confirmed against a real message. No dedicated `senderMatch` entry added yet (exact SMS sender ID unconfirmed) — currently matched via the `GENERIC_UPI` fallback, which works correctly | Live capture, 2026-08-16 |
| ICICI (`ICICIB`) | Grounded, not device-verified | Structure inferred from public examples in the open-source [`transaction-sms-parser`](https://github.com/saurabhgupta050890/transaction-sms-parser) library's docs |
| SBI (`SBIINB`) | Grounded, not device-verified | Generic ATM/debit wording pattern, no bank-specific sample found |
| Axis (`AXISB`) | Grounded, not device-verified | Same source as ICICI; listed as tested by that library |
| Generic UPI fallback | Grounded + now also verified (handles CBI correctly) | Combines the widened match-window fix with a real ECS-style debit sample found via the same source |

**Known gap**: credit card "spend" notifications (e.g.
`"Rs.2000 spent on HDFC Visa Credit Card 4321. Avbl credit limit Rs.50000."`)
use a different structure (`"on CARD_NAME"` instead of `"to/from MERCHANT"`)
and are **not yet matched** by any pattern above — a naive fix (adding `on`
as a merchant-preposition alternative) risks misinterpreting the `"on DATE"`
clause present in most other message formats as a merchant name instead.
Needs a dedicated credit-card-specific pattern later, not a shared one.

**Lesson learned**: don't assume word order or match-window size from
generic examples — the original 40-char lazy-match window was too narrow
for real messages where the merchant/date clause appears further from the
amount than expected (see the ECS sample above, ~70 chars). Widened to an
unbounded lazy `.*?` (still guarded by the existing ReDoS timeout in
`TransactionParser.safeFind`).

**Process for adding a new bank format:**
1. Get 2-3 real (anonymized) sample SMS for the new sender.
2. Add a new entry to `patterns[]` with `senderMatch`, `debitedRegex`, `creditedRegex`.
3. Write a unit test in `TransactionParserTest` asserting correct extraction.
4. Keep regexes simple/anchored — avoid nested quantifiers (`(.*)+` etc.) — see ยง3.6.

This file currently ships bundled in the APK (requires app update to patch).
Moving it to Firebase Remote Config is an Open Item — would let pattern
fixes ship without a Play Store release, at the cost of adding network
access + a validation step server-side.

---

## 7. Open Items / Not Yet Built

- [x] ~~Onboarding flow: explain permissions before requesting them, deep-link to `ACTION_NOTIFICATION_LISTENER_SETTINGS`, request battery-optimization exemption~~ — done 2026-09-04, see ยง2.22 (battery step opens App Info settings rather than a direct exemption request — see that section for why)
- [x] ~~Biometric/PIN app lock + auto-lock on background~~ — done 2026-08-20, see ยง2.16
- [ ] Consider requiring re-authentication to *disable* app lock too, not just to enable it (currently a deliberate simplicity tradeoff)
- [x] ~~"Needs review" queue UI for low-confidence parses~~ — done 2026-08-18 as a banner + full-edit dialog (reuses existing filter infra rather than a separate screen), see ยง2.14
- [x] ~~Manual transaction entry + edit/correct flow~~ — done 2026-08-18 (add via FAB, edit/delete via tapping any transaction)
- [x] ~~Categorization (manual + rule-based auto-categorization)~~ — done, see ยง2.8
- [x] ~~Monthly summary / charts screen~~ — done 2026-08-18 as a custom Canvas chart (Vico dependency still unused, see item below)
- [x] ~~Delete-all-data action in Settings~~ — done 2026-08-18, see ยง2.13
- [ ] In-app privacy/data disclosure screen
- [ ] Play Console Data Safety form draft
- [x] ~~Re-enable SMS fallback path before any signed/release build~~ — superseded 2026-08-18: permanently removed instead, per Google Play policy (see ยง2.12)
- [ ] ~~Get Play Console's Permissions Declaration Form ready for Notification Listener access (justification + demo video) before submission~~ — corrected 2026-09-04: research indicates Notification Listener isn't in Play's enumerated Permissions Declaration Form list (unlike SMS/Accessibility/etc.) — see ยง10.2. Re-verify directly in Play Console before submission rather than trusting this note alone.
- [ ] Write and publish a Privacy Policy page (mandatory for Play Store submission, especially with sensitive permissions)
- [ ] Complete Play Console's Data Safety form
- [ ] Set up release signing (keystore) and test a real `buildTypes.release` build with R8/ProGuard — currently only ever built as debug
- [ ] Decide: bundle vs remote-config for `bank_patterns.json`
- [ ] Gradle wrapper generation + commit (see ยง4 note)
- [ ] Unit tests for `TransactionParser` per bank pattern
- [ ] OEM-specific "allow autostart" guidance screen for MIUI/ColorOS/FuntouchOS etc.
- [x] ~~App icon / branding assets~~ — done, real vector-based adaptive icon shipped (green badge + rupee glyph), see Decision Log 2026-08-15/16
- [ ] Handle multi-SIM / dual-SIM sender variations
- [ ] **Remove temporary `BuildConfig.DEBUG` raw-text logging** in `NotificationCaptureService` once parser accuracy is validated across more real bank/UPI samples — see ยง8 Decision Log 2026-08-16
- [x] ~~Replace `fallbackToDestructiveMigration()` with a real Room `Migration`~~ — done 2026-08-16, see Decision Log
- [ ] Encrypt the backup export file (passphrase-derived AES-GCM) — currently plain JSON, see ยง2.10
- [ ] Charts: add a month picker (currently fixed to "this month") and consider a spending-over-time trend line, not just category breakdown
- [ ] Consider removing the unused Vico dependency from `build.gradle` if the custom Canvas chart approach continues to suffice
- [x] ~~Auto-detect recurring merchants/amounts to suggest reminders automatically~~ — done 2026-08-18, see ยง2.11
- [ ] Verify debited-side (money sent) regex against a real sample — only the credited-side has been confirmed against real data so far
- [ ] Test additional banks/UPI apps beyond Kotak as real samples become available
- [ ] Tune unusual-spend alert thresholds (2.5x / min-3-history are untested starting guesses) once there's realistic usage volume to observe against
- [ ] Recurring detection only matches on exact-ish merchant name (trim+lowercase) — no fuzzy matching for slightly different spellings of the same merchant across messages
- [ ] Balance tracking shows only the single latest balance per source, no history/trend over time
- [x] ~~Fix cross-source duplicate transactions still appearing despite ยง2.15 matching logic~~ — done 2026-09-02: root cause was a check-then-insert race, not the matching criteria; fixed via a single `@Transaction` DAO method, see ยง2.15 amendment
- [x] ~~Restructure bottom nav to free space for the banner ad; surface needs-review count as a badge~~ — done 2026-09-02, see ยง2.20 (superseded 2026-09-03: Search moved off the nav bar entirely into a top-bar overlay, see amendment)
- [x] ~~Gate Backup & Restore + Export to CSV behind Pro subscription~~ — done 2026-09-02, see ยง2.21
- [x] ~~Show net spent/received total, color-coded~~ — done 2026-09-02, see ยง2.20
- [x] ~~Scope home screen to current month only; add a separate monthly-history screen with month/year picker~~ — done 2026-09-02, see ยง2.19
- [ ] **Backfill missing ยง2.17 (Subscriptions/Play Billing) and ยง2.18 (Banner Ads) sections** — this file is currently behind the actual code, which already has `isPro`/`requirePro{}`/`BannerAdView`/Play Billing wiring undocumented here. Found while making the 2026-09-02 changes; not caused by them.
- [ ] Add `CREATE INDEX idx_transactions_timestampMillis` if month/year filtering moves to a DB-level query and shows up as slow at realistic data volumes (currently client-side over already-loaded data, see ยง2.19)
- [ ] Unify `ChartsScreen`'s "this month only" limitation with `MonthlyHistoryScreen`'s month-selection state instead of having two independent month concepts (see ยง2.19)
- [ ] Decide: gray-out-with-upsell vs. full-hide for Pro-gated Settings rows (currently full-hide per explicit direction — see ยง2.21 tradeoff note)
- [x] ~~Bump `compileSdk`/`targetSdk` to 36 and AGP to 9.0+ for the Play target-API requirement~~ — done 2026-09-04, see ยง10.7 (AGP 9.1.0, Gradle 9.1.0, Compose BOM 2026.04.01) — **not yet compiled/tested**, budget a full click-through
- [ ] Regenerate and commit `gradle/wrapper/gradle-wrapper.jar` to match the Gradle 9.1.0 `distributionUrl` bump (ยง10.7) — the jar itself isn't hand-edited, needs a local `gradle wrapper --gradle-version 9.1.0` run
- [ ] Verify edge-to-edge display isn't obscuring content on any screen now that API 36 enforces it unconditionally (ยง10.7) — needs an actual device/emulator check, not just a successful build
- [x] ~~Add a way to hide/reveal account balances rather than always showing them~~ — done 2026-09-04, see ยง10.8

---

## 8. Decision Log

| Date | Decision | Reasoning |
|---|---|---|
| 2026-08-15 | Native Kotlin over Flutter/React Native | App is Android-only anyway (no cross-platform API for SMS/notification access on iOS); native gives smallest footprint and direct API access with no bridge overhead |
| 2026-08-15 | NotificationListenerService as primary, SMS receiver as fallback | Broader capture (covers UPI/banking app notifications, not just SMS) and a more established Play Store review path than raw SMS permission |
| 2026-08-15 | SQLCipher + Keystore over plain Room | Financial data must be encrypted at rest, not just access-controlled |
| 2026-08-15 | Discard raw message text after parsing | Single biggest privacy risk-reduction available; removes most of the value of a DB breach |
| 2026-08-15 | No backend / no INTERNET permission (yet) | Strongest privacy story available; also simplifies Play Store review |
| 2026-08-15 | Regex-based parsing over ML/NLP | Bank/UPI SMS formats are structured enough that regex is lighter, faster, fully explainable, and avoids shipping model weights |
| 2026-08-15 | Removed `allprojects { repositories {...} }` from root `build.gradle` | Conflicted with `settings.gradle`'s `dependencyResolutionManagement { repositoriesMode = FAIL_ON_PROJECT_REPOS }`, which requires repos to be declared only in settings.gradle. `buildscript { repositories {...} }` (for resolving the Gradle/AGP/Kotlin plugins) is unaffected and stays. |
| 2026-08-15 | Pinned `org.gradle.java.home` in `gradle.properties` to a JDK 17 path | Codespaces' default JDK was newer than Gradle 8.5 supports ("Unsupported class file major version 69" = Java 25). Relying on shell `JAVA_HOME` wasn't reliable across Gradle daemon restarts, so pinned explicitly in the project file instead. Path is environment-specific — update if your JDK 17 installs elsewhere. |
| 2026-08-15 | Temporary app icon: `@android:drawable/sym_def_app_icon` | No real icon assets exist yet, and `AndroidManifest.xml` referenced `@mipmap/ic_launcher` which didn't exist, failing `processDebugResources`. Swapped to a built-in system resource to unblock the build. Must be replaced with real branding before any release — tracked in Open Items. |
| 2026-08-15 | Added `androidx.lifecycle:lifecycle-runtime-compose:2.7.0` dependency | `MainActivity.kt` used `collectAsStateWithLifecycle`, which lives in this artifact, not in `lifecycle-runtime-ktx` (which was already present but insufficient). Missing import cascaded into "unresolved reference" errors on `Transaction` fields since the compiler couldn't infer `tx`'s type. |
| 2026-08-15 | Commented out `RECEIVE_SMS`/`READ_SMS` permissions + `SmsReceiver` registration (dev-mode only) | Play Protect fully blocked/canceled sideloaded APK installs requesting this permission pair. Primary capture path (`NotificationListenerService`) is unaffected and sufficient for pipeline testing. Must re-enable before any signed/release build — see ยง3.5. |
| 2026-08-16 | Added `kotlin-serialization` compiler plugin (root `build.gradle` classpath + `app/build.gradle` plugins block) | `kotlinx-serialization-json` runtime library alone is not enough — the compiler plugin is required to actually generate a serializer for `@Serializable` classes. Without it, `BankPatternsLoader.load()` threw `SerializationException: Serializer for class 'BankPatternConfig' is not found` at runtime, causing every `ParseAndStoreWorker` job to fail silently (visible only via `adb logcat`, not in the UI) — no transactions were ever reaching the DB despite notification access being correctly granted. |
| 2026-08-16 | `NotificationCaptureService` now uses notification **title** (not package name) as the sender-matching key | `bankOrSource`/pattern matching was comparing against `pkg` (e.g. `com.google.android.apps.messaging`), which never matches any `senderMatch` value like `HDFCBK`. The title field carries the actual SMS sender ID for default-messaging-app notifications. |
| 2026-08-16 | Rewrote `bank_patterns.json` regexes to handle keyword-before-amount phrasing (e.g. Kotak's `"Received Rs.1.00 ... from X"`), not just amount-before-keyword (`"Rs.500 debited ... to X"`) | Real captured sample (`JK-KOTAKB-S: "Received Rs.1.00 in your Kotak Bank AC 2863 from Mr GAURAV KUMAR on 16-08-26..."`) revealed our original assumption about word order was wrong for at least this bank. New regexes use optional non-capturing keyword groups on both sides of the amount so capture-group indices stay fixed regardless of which side matched. Verified against the real sample — see ยง6. Debit-side ordering is inferred/untested pending a real debit sample. |
| 2026-08-16 | Added `(?s)` DOTALL flag and made the counterparty clause fully optional in `bank_patterns.json` | Real HDFC sample was multi-line (`"Sent Rs.1.00\nFrom HDFC Bank...\nTo Mr GAURAV KUMAR"`) — `.` doesn't match `\n` by default, so the lazy `.*?` couldn't cross line breaks. Real Slice sample has no counterparty name at all (`"Received Rs. 1 on ... in your A/c ... via UPI"`), so the "from X" clause needed to become optional rather than mandatory. |
| 2026-08-16 | **Moved direction detection out of regex-match-order and into explicit keyword search** in `TransactionParser.parse()` | Making the counterparty clause optional (previous fix) had a side effect: `debitedRegex`'s "to X" clause could spuriously match credit messages too, since "to" is a generic preposition (e.g. real HDFC sample: `"Rs.1.00 credited **to** HDFC Bank A/c..."` — "to" here refers to the account, not a debit recipient). This caused a real credited transaction to be misclassified as SENT with merchant "Unknown". Fixed by determining `Direction` first via an explicit `\b(credited|received)\b` vs `\b(debited|sent|spent|withdrawn|paid)\b` keyword check, then running only the matching regex for extraction — debit and credit paths can no longer cross-match each other. Verified against all 5 real samples collected so far (Kotak×2, HDFC×2, Slice). |
| 2026-08-16 | Added `(` to the counterparty capture's stop-boundary lookahead | Real HDFC credit sample's counterparty is a VPA followed by `" (UPI ..."` — the `(` wasn't in the original stop-character set (`.`, `,`, `" on"`, end-of-string), so the 30-char-capped lazy capture ran out of room before finding a valid stop point and the whole optional clause failed to match, showing "Unknown" instead of the VPA. |
| 2026-08-16 | Widened stop-boundary to include `"via"` and `"is"`, and added `"payment"` as a SENT-direction keyword | Real Central Bank of India sample (`"...credited by Rs. 1.00 on ... via UPI from Mr GAURAV KUMAR           via Ref No..."`) had extra whitespace before a `"via"` clause the old boundary didn't recognize, so counterparty capture ran past its cap — same root cause as the HDFC `(` fix, different terminator word. Separately, a real Slice sample (`"UPI payment of Rs. 1 from a/c... to GAURAV KUMAR is successful..."`) contains no debited/sent/paid/spent/withdrawn keyword at all, only "payment", so it was being classified `UNKNOWN` outright — not a boundary issue, a missing direction signal. Both fixes verified together against all 5 previously-working real samples (no regressions) plus the 2 new ones. |
| 2026-08-16 | **Replaced `fallbackToDestructiveMigration()` with an explicit `Migration(1, 2)`** | User reported losing all transaction data on every app update, and traced it to two compounding causes: (1) using `adb uninstall` + `install` instead of `adb install -r`, which wipes app-private storage regardless of any DB-level fix; (2) `fallbackToDestructiveMigration()` meant *any* schema version bump — even via `-r` reinstall — dropped and recreated the entire database instead of upgrading it in place, which is what actually happened during the categories/notes/reminders update. Fixed by writing a real migration (`ALTER TABLE ... ADD COLUMN` + `CREATE TABLE reminders`) and removing the destructive fallback entirely. Past data lost before this fix is **not recoverable** — `allowBackup="false"` and Keystore-tied encryption mean there was never a copy anywhere outside the wiped app storage. Going forward, a missing migration now throws a crash during development rather than silently deleting data — a deliberate tradeoff (see ยง2.8). |
| 2026-08-16 | Added temporary `BuildConfig.DEBUG`-gated raw-text log in `NotificationCaptureService` | Needed to see real message formats to fix regex patterns, since our design intentionally never persists raw text. Gated so it can never ship in a release build (`if (BuildConfig.DEBUG)`); required adding `buildConfig true` to `buildFeatures`. Must be removed once parser accuracy is validated across more banks — tracked in Open Items. |
| 2026-08-18 | **Permanently removed `RECEIVE_SMS`/`READ_SMS` and `SmsReceiver`** (superseding the earlier "temporarily disabled for dev" state) | Web search confirmed Google's SMS and Call Log Permissions policy restricts these to default SMS/Phone/Assistant handler apps, and flags even inert/commented manifest declarations during review. An expense tracker cannot legitimately declare these. `NotificationListenerService` had already been validated as sufficient across every real message sample collected (7+ formats, 4 banks) — this change costs no functionality and removes a real Play Store rejection risk. See ยง2.12. |
| 2026-08-18 | Manual ("Cash") transactions get full edit (amount/direction/merchant) + delete; auto-captured transactions get category/note/tags-only edit + delete | User requested update/delete for manually-added spend entries. Restricted full-field editing to manual entries specifically — allowing arbitrary amount/direction edits on a real captured bank message would let the displayed data silently diverge from what the bank actually reported, undermining the app's core trust proposition. Delete is available on both types since removing a wrongly-parsed or unwanted row is a different, safer operation than editing its financial facts. |
| 2026-08-18 | Balance parsing implemented as one bank-agnostic regex rather than per-bank `bank_patterns.json` entries | Both real samples with balance info (ECS-style, Slice) use the same "Avl Bal"/"Avl. Bal." convention despite being different senders — a shared convention across banks, unlike the amount/direction wording which does vary by bank. Applying one regex to every message avoids duplicating it across every `bank_patterns.json` entry for no accuracy benefit. |
| 2026-08-18 | Recurring-suggestion dismissals stored in SharedPreferences, not a new Room table | Deliberately lightweight for a feature this minor — avoids another schema migration for data that's inherently low-stakes (a dismissed-suggestion list) and where the underlying merchant names are already visible elsewhere in the app's unencrypted UI, so this isn't a new privacy exposure. |
| 2026-08-18 | Unusual-spend threshold set to 2.5× category average with a minimum 3-transaction history gate | Mean-based and simple by design (no ML), consistent with the regex-based parser and Canvas-based charts elsewhere in the project. The minimum-history gate specifically prevents every category's first-ever transaction from being flagged as "unusual" relative to an undefined baseline. Thresholds are arbitrary starting points, not tuned against real usage data yet — may need adjustment once there's a realistic transaction volume to observe false-positive/negative rates against. |
| 2026-09-02 | Fixed cross-source duplicate insertion via a single `@Transaction` DAO method instead of a coroutine `Mutex` or app-level lock | Room already serializes concurrent `@Transaction` suspend-function callers through its internal transaction executor — no new locking primitive needed. Simpler and avoids a whole class of "forgot to acquire the lock at some other call site" bugs a hand-rolled `Mutex` would risk. |
| 2026-09-02 | Search/Filter/Sort/Needs-Review moved to a dedicated 5th nav tab rather than a top-app-bar overflow menu or bottom sheet | A persistent nav tab keeps the review-count badge always visible (parity with the previous always-visible banner), and frees the Transactions tab's top region for the banner ad without scroll-dependent show/hide logic for the search chrome. |
| 2026-09-02 | Home screen scoped to current month by filtering the existing in-memory `allTransactions` list via `MonthRange`, rather than adding a new DB-level range query | Keeps the change low-risk — `Charts`/`Budgets`/`Reminders` already depend on the same fully-loaded `allTransactions` Flow, so introducing a second, differently-scoped Flow risked subtle inconsistencies for a first pass. Revisit as a DB query (with a supporting index) if data volume makes the client-side filter a measured problem — tracked in Open Items. |
| 2026-09-02 | `MonthRange` built on `java.util.Calendar`, not `java.time.YearMonth` | minSdk 24 with no `coreLibraryDesugaring` configured in `app/build.gradle` means `java.time` isn't safely available on every supported device; using it would have been a build/runtime-compatibility mistake. Matches the `Calendar`-based logic already in `filterTransactions()`. |
| 2026-09-02 | `MonthRange` implements `Serializable` | Needed for `rememberSaveable` on `MonthlyHistoryScreen`'s selected-month state — a plain Kotlin data class isn't saveable across process death/config change without this, and would throw at runtime the first time Compose tried to save it. |
| 2026-09-02 | Monthly-vs-yearly summary preference stored in `SharedPreferences` (new `SummaryPeriodStore`), not a new Room column/table | Same reasoning as the 2026-08-18 dismissed-recurring-suggestions decision — a single low-stakes UI preference doesn't justify a schema migration. |
| 2026-09-02 | Backup & Restore + CSV Export fully hidden (not grayed-out-with-upsell) for free-tier users | Matches explicit product direction this session. Tracked as a reconsiderable tradeoff in Open Items, since it trades a conversion-nudge opportunity for simplicity/literalness. |
| 2026-09-03 | Restored tap-to-filter on Sent/Received as a local per-screen state, rather than routing taps to the Search overlay | Real usage showed people relied on the quick in-place toggle on the home screen itself; sending them elsewhere for something that used to be a single tap would have been a regression disguised as a simplification. Kept deliberately separate from `SearchReviewScreen`'s own filter state (no NEEDS_REVIEW option, doesn't persist as a saved search) since the two serve different purposes — quick glance vs. deliberate search. |
| 2026-09-03 | Restored a second banner ad at the bottom of `TransactionsScreen`, in addition to the new top placement | Moving one ad to the top to use the freed-up space was the actual ask; dropping the bottom placement entirely was an unrequested side effect of that change. The month-scoped list is short enough now that both fit without crowding the actual transaction data. |
| 2026-09-03 | Reworked Search from a 5th bottom-nav tab into a top-bar-icon-triggered overlay | A nav tab is a destination that replaces the current screen; search is a transient action people expect to dismiss back into whatever they were looking at (typically the current-month Transactions list). Reusing the existing `showSettings`/`showMonthlyHistory` overlay pattern kept the change small and consistent, and incidentally un-crowds the bottom nav back to 4 items. |
| 2026-09-04 | First-launch onboarding built as a fixed 3-page flow with a plain enum + Next buttons, no pager library | Consistent with the project's recurring preference for plain Compose over an unfamiliar library's exact API (same reasoning as the Canvas-based Charts screen over Vico) — three fixed pages don't need a pager's swipe/animation machinery. |
| 2026-09-04 | Onboarding tracks "has seen the disclosure," not "has granted the permission" | Forcing the full 3-page flow again on every launch until the user grants notification access would be worse than the existing `OnboardingBanner` reminder it falls back to after a "Skip for now." The disclosure only needs to happen once; the reminder can be ongoing and lighter-weight. |
| 2026-09-04 | Battery-settings onboarding step opens App Info, not a direct `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` dialog | The direct exemption intent requires declaring `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` in the manifest, itself a Play Console-restricted permission needing a core-functionality justification. Battery exemption is a reliability nice-to-have here, not core functionality, so it wouldn't clear that bar — opening the plain App Info screen achieves the same end for a motivated user with zero manifest/Play-declaration risk. |
| 2026-09-04 | Compose BOM bumped to 2026.04.01, not the newest available (2026.08.00) | The newer BOM requires compileSdk 37/AGP 9.1.1+, beyond what Play's actual deadline requires (API 36). Matching the exact requirement rather than chasing the latest BOM avoided an unnecessary, unrequested second SDK-level jump bundled into the same change. |
| 2026-09-04 | `androidx.fragment:fragment-ktx` left unbumped during the AGP 9.1.0/API 36 migration | This app only uses `FragmentActivity` for `BiometricPrompt` compatibility, not fragment transactions — it isn't in the predictive-back-critical path the way `activity-compose` is, so bumping it preemptively without a specific reason would have been an unnecessary extra variable in an already large toolchain change. |
| 2026-09-04 | Account balances hidden by default (`BalanceVisibilityStore`), revealed via an explicit eye-icon tap, rather than always shown | A bank/account balance is a "how much money do I have in total" figure, materially more sensitive than any single transaction amount — masking by default protects against casual shoulder-surfing without requiring a settings trip to turn the feature off entirely. |
| 2026-09-28 | Removed stray `.rej`/`.patch` files from the repo | A `.rej` file under `assets/` was shipping inside the APK. NOTE: `bug` still has `applicationId com.expensetracker` and versionCode 11 while `main` has `com.autoexpensetracker` / 12 - reconcile before any release built from `bug`. |
| 2026-09-28 | Direction is now decided by the FIRST strong keyword (`debited|sent|spent|withdrawn` vs `credited|received`); `paid`/`payment` only decide when no strong keyword exists | The old rule ("credited/received anywhere => RECEIVED") flipped debit alerts that mention a credit later ("...debited...; RAJESH credited", IMPS beneficiary "credited", "cashback will be credited"). Verified against constructed variants plus every real-message fragment documented in this file; 0 regressions. Known tradeoff: a credit alert that opens with "Sent by X ..." now reads as SENT. |
| 2026-09-28 | `excludeKeywords` matched as whole words, not substrings | Bare substring `OTP` dropped real transactions to merchants like DotPe/Hotpot, and `ipo` dropped Tripod. `mandate` left unchanged pending a real UPI AutoPay debit sample. |
| 2026-09-28 | Security-disclaimer stripping also accepts `disclose`/`reveal`, `this`/`the`, and `and`/`&` separators | Same false-rejection class as the 2026-09-20/21 fixes. Verified on constructed variants only - no real samples of these phrasings yet. |
| 2026-09-28 | Notification text is parsed in-process and written straight to the SQLCipher DB (`TransactionIngestor`); the listener no longer enqueues `ParseAndStoreWorker` | WorkManager persists input Data in its own UNENCRYPTED SQLite DB, which put full raw message text (account digits, balances, names) on disk, contradicting Security section 2. `ParseAndStoreWorker` is kept as a legacy shim so jobs queued by older versions still run; delete it once old versions are gone. Trade-off: no WorkManager retry - replaced by 3 in-process attempts. |
| 2026-09-28 | Backup restore runs in a single Room transaction, with file I/O off the main thread and validation before any delete; export no longer reports success when the output stream is null | Old restore deleted all three tables then inserted row by row with no transaction - a failure or kill midway destroyed the user's data. |
| 2026-09-28 | DB passphrase persisted with `commit()` instead of `apply()`, and a failed write aborts | An async flush lost to process death would leave a database encrypted with a key that was never stored (permanent lockout). |
| 2026-09-28 | Turning App Lock OFF now requires the same biometric/PIN confirmation as turning it ON, unless the device has no screen lock/biometric enrolled at all | Previously anyone holding the unlocked phone could disable App Lock with a single tap - the documented "known gap". The no-credential escape hatch (`AppLockManager.deviceHasNoCredential`) avoids permanently locking a user out if they remove their device PIN after enabling App Lock. |
| 2026-09-28 | `FLAG_SECURE` set on the window while App Lock is enabled | The Recents thumbnail and screenshots showed balances/transactions even while "locked". Trade-off: the user cannot screenshot the app at all while the lock is on. |
| 2026-09-28 | Backup/restore now includes `ManualBalanceStore` (manual account balances + hidden sources); "Delete all data" now also clears `ManualBalanceStore` and `DismissedSuggestionsStore` | Both live in plain SharedPreferences outside the encrypted DB, and neither is a `Transaction`/`Reminder`/`Budget` row - they were silently skipped by both backup and delete-all, so bank names and balances survived a "delete everything" and were missing from restores. New `BackupPayload` fields are nullable so restoring an OLD backup doesn't wipe current manual balances. "Delete all data" is now one atomic `withTransaction` for the DB tables. |
| 2026-09-28 | CSV export prefixes fields starting with `= + - @` (or tab/CR) with a `'` | Formula/CSV injection: `bankOrSource` and merchant text come from notification titles, which a spoofed sender can control. Only applied to free-text columns, never Amount/Balance After (a leading `-` there is a legitimate negative number). |
| 2026-09-28 | `BillingManager`: `refreshEntitlement()` reconnects if the client isn't ready instead of silently failing; guards against overlapping `startConnection()` calls; `onBillingServiceDisconnected` no longer claims auto-reconnect (it doesn't); `ITEM_ALREADY_OWNED` now triggers a re-query; `onResume()` calls `refreshEntitlement()` | A disconnected/never-connected client made every `queryPurchasesAsync` silently fail, and a stale local `isPro` could show ads to a paying subscriber or grant Pro to a lapsed one until the next successful query, with no path back if the comment's claimed auto-reconnect never actually fired. |
| 2026-09-28 | Exact-hash duplicate check (`existsByHashNear`) bounded to a +/-24h window instead of matching on hash alone, unbounded in time | A genuinely separate later transaction with identical text (a generic app notification with no amount/ref baked in, same merchant/amount on a different day) was silently dropped forever. 24h is generous enough to still catch a notification re-posted/updated well after the 90s cross-source window, which exists for a different purpose (two apps reporting one real-world event close together). |
| 2026-09-28 | `NotificationCaptureService`'s known-finance-package check uses exact package-name equality instead of `startsWith` | Android package names are unique per device (a second app can't install under an existing one's exact name without the same signing key). `startsWith` matched any package merely beginning with a listed name, e.g. a lookalike `com.phonepe.apphelper` would have been trusted as PhonePe and had its notifications parsed as real transactions. |
| 2026-09-28 | `ReminderCheckWorker` fires when `todayDay >= effectiveDueDay` (still monthly-guarded), not `==` | Periodic WorkManager runs can be delayed by Doze/OEM battery managers. If the worker didn't happen to run on the exact due day, the reminder was silently skipped for the entire month. |
| 2026-09-28 | BudgetsScreen projects full-month spend from the current daily run rate (spent so far / days elapsed * days in month) and shows "On track to cross by X" before the limit is actually hit; a matching one-time-per-category-per-month push notification (`BudgetWarningDetector`) fires at whichever comes first, the projection crossing or the actual spend crossing | Budgets previously only ever showed "over budget" AFTER the limit was already crossed, and only if the user opened the app. Guarded to >=3 elapsed days in the month, same as the existing over-budget bar, so one or two early big-ticket purchases don't produce a wildly overstated projection on the 1st/2nd. |
| 2026-09-28 | ChartsScreen: added a month picker (prev/next arrows + a tappable trailing-6-months bar chart) instead of being hardcoded to "this month"; the full-screen empty state now only triggers when there is NO data at all, not just an empty selected month | Was a documented open item — "this month" was the only view. The empty-state condition had to change too: `byCategory.isEmpty()` alone used to gate the whole screen, which would have trapped a user on a dead-end screen with no picker if they navigated to a month with zero spend. |
| 2026-09-28 | New `SubscriptionPriceChangeDetector`: flags a recurring merchant whose latest charge breaks a previously-stable price (baseline = all occurrences except the latest, itself required to be internally consistent); shown as a dismissible "Price changes detected" section on RemindersScreen and a one-time push notification per detected change | `RecurringDetector` requires EVERY occurrence to sit within its tolerance of the average, so a merchant whose price actually changed (Netflix ₹199 -> ₹249) simply stopped being suggested — the change itself was invisible. Deliberately compares only the latest charge to the prior baseline average, not a true multi-step trend; documented limitation: a merchant that creeps up gradually only gets flagged once the cumulative drift crosses the threshold, not on the first small increase. Verified against constructed scenarios (stable-then-hike, GST-level rounding noise, no stable baseline, only 2 occurrences, a discount decrease, gradual creep) before shipping — see decision log reasoning in `SubscriptionPriceChangeDetector.kt`. |
| 2026-09-28 | New CSV bank-statement importer (`StatementCsvParser` + `StatementImporter`), exposed as a Pro-gated "Import bank statement" row in Settings | Notification capture only sees data from install day forward; this lets a user backfill history from a CSV their bank already lets them download. Auto-detects column layout from a fixed set of header-name variants (HDFC/ICICI/SBI/Axis-style debit+credit columns, or a single amount+Dr/Cr-type column); throws a specific error rather than guessing when nothing matches. Statement rows carry no time-of-day, so the existing 90s cross-source dedup window (sized for two apps reporting one real event) would not catch a statement row duplicating an already-captured notification transaction from earlier the same day — added a same-calendar-day (direction + amount) check specifically for that, ahead of the existing `insertIfNotDuplicate` safety net. NOT YET VERIFIED against a real downloaded bank statement — the header-variant list came from commonly-documented formats, not an actual export file; only tested against constructed CSV samples (see decision log entry, and simulation notes). No manual column-remapping UI and no PDF statement support in this first version — if a bank's CSV uses unrecognized headers, import fails with an explanatory error rather than misreading it. |
| 2026-09-28 | New shared `MerchantMatcher` (fuzzy merchant grouping: strips punctuation/reference numbers/generic transaction-type words, groups by the remaining first "brand" token); wired into both `RecurringDetector` and `SubscriptionPriceChangeDetector`, replacing their previous exact trim+lowercase grouping | Fixed a documented open item. "SWIGGY BANGALORE", "SWIGGY*BANGALORE" and "Swiggy" were previously three unrelated merchants with too few occurrences each to ever be detected as recurring or flagged for a price change. Deliberately simple (single-token key, no edit-distance/ML) with a known tradeoff: two distinct merchants sharing a first word (e.g. "GOOGLE *YOUTUBEPREM" vs "GOOGLE *YOUTUBEMUSIC") can over-merge into one fuzzy group — accepted because both callers' existing amount-consistency tolerance check still has to pass for a suggestion/alert to fire, and two genuinely different subscriptions almost always have different prices, so an over-merged group typically just produces no suggestion rather than a wrong one. Verified against constructed cases, specifically including a "UPI-SWIGGY-500200" vs "UPI-ZOMATO-500201" trap to confirm a shared generic prefix doesn't merge unrelated brands, before being wired in. `RecurringDetector`'s dismissed/existing-reminder check now also checks every exact spelling within a fuzzy group, not just the fuzzy key, so a merchant dismissed under one spelling doesn't resurface under a variant. |
| 2026-09-28 | Implemented purchase signature verification (`PurchaseSignatureVerifier`), using the Play Console Licensing public key the user supplied; wired into `BillingManager.refreshEntitlement()` as an additional required condition alongside `PurchaseState.PURCHASED` | Closes the last open item from the security audit. Previously any purchase the Billing library reported as PURCHASED was trusted outright, with nothing cryptographically tying that local answer to Google - a modified APK or a patching tool on a rooted device could fake it. Standard documented scheme (SHA1withRSA over `purchase.originalJson`, verified against `purchase.signature`) - confirmed current against the live `Purchase` API reference before implementing, given this file has already been burned once assuming a Billing-Library API surface without checking (see the SubscriptionUpdateParams note above). The supplied key was validated as a well-formed 2048-bit RSA X.509 SubjectPublicKeyInfo (exponent 65537) with a standard crypto library before being embedded, split across three concatenated constants (a mild speed bump against casual reverse-engineering, not real secrecy - this key is necessarily public once shipped in the APK, unlike the release signing key). Fails CLOSED on any error. HONEST LIMIT: this is still local-only verification - a sophisticated attacker intercepting Play Services communication directly (not just patching the APK) can still return a fabricated response that passes this check; only a backend calling the Play Developer API is fully airtight, which is out of scope for this app's deliberate no-backend architecture. NOT RUNTIME-TESTED (no compiler/device available) - please verify against a REAL purchase on an internal/closed testing track before relying on this in production. |
| 2026-09-28 | New `SalaryDetector`: finds a recurring large credit (salary/main income) by clustering each month's single largest RECEIVED transaction within 15% of each other across 2+ months; new "Since your last salary credit" card on the Home dashboard shows spend/days since the last confirmed occurrence, absent entirely (not an empty state) when no pattern is confirmed yet | New feature, not a bug fix. Per-month MAX (not every credit) naturally excludes same-month noise like interest or a small refund without needing to know anything about what salary "should" look like; a one-off large transfer in some other month becomes that month's candidate but doesn't join the cluster unless it recurs at a similar amount, so it doesn't break detection. 15% tolerance, not the 25% first tried - simulation caught a false positive at 25% (two unrelated one-off payments coincidentally within 25% of each other, misread as "salary"); 15% (matching RecurringDetector/SubscriptionPriceChangeDetector) did not, and was re-verified against several more constructed edge cases (exact/near-boundary tolerance, a month with no credit at all, multiple credits in one month, salary not yet landed this month) before shipping. Deliberately shows nothing rather than a low-confidence guess, since an assertive "your salary was X" card based on a shaky match could look authoritative to someone glancing at their phone. |
| 2026-09-28 | Fixed a real compile error caught by CI: `SincePaydayCard`'s progress bar read `MaterialTheme.colorScheme.primary` (a @Composable property) directly inside the `Canvas` draw lambda, which runs as `DrawScope`, not a @Composable context. Hoisted the read to a `val progressColor` before the `Canvas` call | This is the first genuinely compiler-caught bug in the whole collaboration (`./gradlew assembleDebug --stacktrace` in CI, error at DashboardScreen.kt:383:85) - a category of mistake that syntax-parsing alone (this environment has no Android SDK/Compose compiler) cannot catch, since the code was syntactically valid Kotlin, just semantically invalid Compose usage. Scanned every other `Canvas` block in the codebase for the same pattern (a `MaterialTheme` read inside the draw lambda) after finding this one - none found. |
| 2026-10-07 | Home "Today" card now shows today's NET (received - sent, same sign convention as the monthly hero card) with Sent and Received broken out beneath it; the comparison chips/trend line still compare SPENDING only | The card previously showed only today's sent figure, so received money (and the day's net) was only visible in the month-level hero card. Per-day helper generalised to `totalOnDay(direction, start)`; `spendOnDay` kept as a wrapper so the comparison code is untouched. |
| 2026-10-07 | Transaction list day headers show that day's net (received - sent) right-aligned to the amount column; day grouping now keys on the full `yyyy-MM-dd` date instead of the "EEE, d MMM" label | The net follows whatever is displayed (filters/search), like the rows do. The old label key had no year, so in an all-time list two different years' same weekday+date could share a header - harmless as a label, wrong once a header carries a summed figure. Also applies to `MonthlyHistoryScreen`, which reuses `TransactionList`. Unknown-direction rows count as neither, matching the hero card. |
| 2026-10-07 | Account balances group by `BankSourceMatcher.accountKey` (bank code with the 2-letter route prefix and 1-letter T/S/P/G suffix stripped) instead of the raw sender string; manual overrides, hide/delete and the history chart all match by the same key | One real account showed as two cards ("JD-SLCBNK-T" vs "JK-SLCBNK-T", balances 1,74,133.31 vs 1,73,669.31 one minute apart) because the same bank arrives on different SMS routes. Key pattern is case-sensitive/uppercase-only so hand-typed names ("My-Bank") are never prefix-stripped and merged. Hiding an auto card hides all route variants; manual cards keep exact-source hiding so "+ Add account" always shows. Persisted store format unchanged. Known limitation (pre-existing): a sender ID doesn't say which account, so two accounts at the same bank under one sender code remain one card. |
| 2026-10-07 | Balance extraction is now two-tier: the original "Avl Bal" regex first (unchanged), then a fallback for other labels ("Available Balance is", "Bal", "Balance:", "Clear/Current/Closing Bal", "Total Avail.bal", rupee sign...) guarded by a qualifier check that rejects min/minimum/outstanding/due/limit/maintain/EMI/loan/average/monthly figures | Cause of "balance not fetched for most banks": a single regex that only understood the literal phrase "Avl Bal". Measured on a 30-message corpus: old 4/20 positives, new 20/20, 0/10 traps wrongly parsed, verified formats unchanged; the test ran against the regex strings extracted from the committed Kotlin, not a separate copy. CAVEAT: only the Union Bank / Slice / ECS "Avl Bal" formats are real samples; every other phrasing is CONSTRUCTED from commonly seen bank wording and has not been verified against a real message from that bank. Many UPI debit/credit alerts (HDFC, SBI, Kotak, Axis) contain no balance at all - nothing to extract there. Negative/overdraft balances are not handled. |
| 2026-10-08 | History screen (was "Monthly History") has a Day / Month / Year selector. `SummaryPeriod` gained `DAY`; the saved preference is the same `SummaryPeriodStore` SharedPreferences value, and the old stored strings "MONTH"/"YEAR" remain valid. Screen titled "History"; the Transactions-tab button now reads "History" instead of "See all months" | The old two-way toggle ("This month" / "2026") only rescoped a totals card while the list underneath still showed one month, so it was a half-built version of this. Behaviour change worth knowing: a user whose saved value was "YEAR" now opens the Jan-Dec table rather than year totals over a month list. Drilling from the Year table into a month sets the screen's `period` WITHOUT saving it, so browsing one month never overwrites a saved "Year" preference; only tapping the selector saves. |
| 2026-10-08 | Year view: a Jan-Dec table of received / sent / net per month (`PeriodBreakdown.forYear`), year total pinned directly under the column headings, whole rupees (no paise), a thin bar per month showing sent relative to the year's biggest month, months with no data shown as dashes and not tappable, months after today omitted for the current year, tapping a month opens it | Modelled on the reference app's "Yearly view". Totals follow the same rules as the monthly hero card (needs-review rows count; UNKNOWN direction is neither received nor sent). Whole rupees because four money columns do not fit at paise precision on a phone and paise add nothing at year scale. |
| 2026-10-08 | Day view: `DayRange` (year/month/day, mirrors `MonthRange`), prev/next arrows (next disabled on/after today), and a Material3 `DatePickerDialog` on the label. The picker's value is converted through UTC (`toUtcPickerMillis` / `fromUtcPickerMillis`) | Material3's DatePicker returns UTC-midnight millis for the chosen calendar date. Reading that with the device's local zone gives the PREVIOUS day anywhere west of UTC - a bug that cannot appear in India (UTC+5:30), so it would have passed all of this project's own testing and broken the day picker for users in the Americas. `DayRange.label()` builds its formatter per call because a cached `SimpleDateFormat` keeps the time zone from class-load. Future dates chosen in the picker are clamped to today. |
| 2026-10-08 | How the Day/Month/Year work was verified: the pure logic (`MonthRange`, `DayRange`, `PeriodBreakdown`) was compiled and RUN with a real `kotlinc`; the Compose UI was NOT compiled | The logic files were compiled with the Room `Transaction` and `Direction` types stubbed (the code reads only amount, direction and timestampMillis) and exercised by 252 checks across six time zones (Asia/Kolkata, UTC, America/Los_Angeles, Pacific/Auckland, Australia/Lord_Howe, America/St_Johns): day and year boundary instants (23:59:59.999 / 00:00:00.000), month/year/leap-day navigation, the picker round-trip, and year aggregation. A mutation check showed the tests are not vacuous - deliberately breaking the UTC conversion and the year filter produced 38 failures. NOT covered: `MonthlyHistoryScreen`, `YearBreakdown` and `DayPickerDialog` - there is no Compose/Android toolchain in this environment, so they were only syntax-checked and cross-checked by hand; CI is the first real compile. The `kotlinc` available is old (1.3), so the logic files avoid newer stdlib functions on purpose. |
| 2026-10-12 | Notification capture: the bank-sender-shape fallback now accepts the optional "-T"/"-S"/"-P"/"-G" traffic suffix (`SenderShape`, tested). Previously `^(?:[A-Z]{2}-)?[A-Z0-9]{6}$` rejected "JD-SLCBNK-T", "CP-HDFCBN-S" etc. - the common real form, including the senders in this app's own data | Reported: a Redmi Note 15 SE captured nothing. The shape check is the only thing that admits an SMS app that is not in the known-package list and was not detected as the default SMS app, so a suffix-less pattern silently dropped nearly every suffixed sender in exactly that situation. CAUSE NOT PROVEN for that phone - no logs were available - this is one of several defects found; see the next entries. |
| 2026-10-12 | Notification capture: conversation (MessagingStyle) notifications are now read from "android.messages" with each message's own timestamp (`NotificationLines`), skipping "N new messages" headers and messages already handled for that notification; the default-SMS-app lookup is refreshed at most every 10 minutes instead of only on listener connect | The old code comment claimed "android.textLines" covered MessagingStyle; it only covers InboxStyle, so a burst of SMS lost all but the last, and a "3 new messages" header could be parsed as content. Each line keeps ITS OWN time because the exact-hash dedup window is centred on the transaction timestamp: stamping a re-read old message "now" would insert it a second time. If the extra is absent/unrecognised the code falls back to the previous plain-text path, so this can only add coverage. The cached default SMS app went stale when the user switched SMS apps. NOT TESTED on a device. |
| 2026-10-12 | New capture-status screen (Settings > "Capture status & help") backed by `CaptureHealthStore` (four timestamps, no message content) and `CaptureDiagnosis` (a plain-language verdict: access off / never connected / no messages yet / messages not recognised / working), with Xiaomi/Redmi/POCO battery + Autostart steps, an "Allow restricted settings" note for APK installs, and shortcuts to the relevant system screens | The existing "Notification access - Granted" row only reflects the PERMISSION. On phones whose battery manager kills background apps (Xiaomi notably) the permission stays on while Android stops delivering notifications, so a user - and the developer - could not tell "not delivered" from "delivered but not recognised". The Xiaomi guidance comes from community/third-party guides (consistent with each other, none from Xiaomi); menu names vary by MIUI/HyperOS version, and the Xiaomi Autostart shortcut is an OEM-internal screen that could not be tested here - it falls back to the standard App info page. Timestamps are deliberately not wiped by "Delete all data": they contain nothing personal. |
| 2026-10-12 | Review prompt: threshold lowered from 10 to 5 auto-captured transactions (now in `ReviewPolicy`, tested); eligibility is checked on every foreground start while the app is unlocked, at most once per process, instead of only when the Activity is created; the helper logs why Google's request failed (debug builds) | The reported symptom ("not prompted after 5 transactions") had several independent causes: the code required 10, not 5; the check ran only in a LaunchedEffect(Unit), i.e. once per Activity creation, so transactions captured while the app sat in the background were never noticed on a plain resume; and the In-App Review API silently does nothing for a build not installed from Google Play (a sideloaded/adb APK), with the failure swallowed. Google also rations the dialog, and the app cannot see whether it was shown - so even a correct request is not guaranteed to display. The once-per-process guard exists because the persisted cooldown only starts after a SUCCESSFUL request, so without it a failing request would repeat on every resume. |
| 2026-10-12 | `TransactionIngestor`: the review counter and capture timestamp are now recorded immediately after the insert, and each optional post-insert step (unusual-spend alert, budget warning, price-change alert, widget refresh) runs isolated in `runExtra` | Defect I introduced earlier: the counter and widget refresh ran AFTER three notification detectors with no isolation, so any exception in one of them skipped both for that transaction, and enqueue()'s retry could not recover it (on retry the transaction is already stored and is skipped as a duplicate). Whether this actually fired for anyone is unknown. |
| 2026-10-12 | Settings gained "Rate on Google Play" (opens the store listing via the app's own package name) and "Share with a friend" (share sheet with the listing link) | Google rations the in-app review pop-up and never shows it on sideloaded builds, so it cannot serve as a user-initiated "Rate this app" button; the store link always works. Share gives people a zero-cost way to recommend the app. |
| 2026-10-12 | How the above was verified: the pure logic (`SenderShape`, `NotificationLines`, `CaptureDiagnosis`, `ReviewPolicy`, `RelativeTime`) was compiled and run with a real `kotlinc` - 67 checks - and mutation-checked (restoring the old threshold of 10 and the suffix-less sender pattern produced 11 failures). The Android-bound code (listener service, ingestor, settings UI, stores, OEM intents) was only syntax-checked and cross-checked by hand; CI is the first real compile, and none of it has run on a device | Stated plainly so the next reader doesn't mistake "tests pass" for "verified on a Redmi". |
| 2026-10-20 | Ads: one adaptive (anchored) banner now sits directly above the bottom navigation bar and shows on all five tabs (Home, Transactions, Charts, Budgets, Reminders) for free users once UMP consent is resolved. The two per-screen banners on Transactions were removed (the top one pushed the list down), along with the now-unused `isPro`/`canRequestAds` parameters of `TransactionsScreen` and four unused `BannerAdView` imports. `BannerAdView` keeps one `AdView` alive, collapses to zero height on failure, and retries up to 5 times, a minute apart (it used to give up for the life of the screen). Settings keeps its own banner (the nav bar is hidden there). | Ads only showed on 2 screens because each screen placed its own banner. A shell-level slot loads once instead of on every tab switch. Padding and a surface background separate the ad from the nav icons, because AdMob penalises ads that invite accidental taps - exact policy wording was not checked. **Unverified:** no compile and no device run; the banner returned HTTP 403 / code 3 in earlier tests, so whether the new unit fills is unknown. |
| 2026-10-20 | Charts tab redesign: month switcher and a Spent / Received / Net card at the top; a donut by category (stable colour per category, percent and amount per row); a new daily-spending bar chart with a dashed daily-average line and the peak day highlighted; the 6-month trend now shows spent AND received side by side. Account balances moved to the bottom of the tab. New `ChartMath` holds the arithmetic (days in month, per-day totals, elapsed days for the average, bar fractions, percent label). | The old trend bars were sized as a fraction of a column that also held the labels, so the tallest bar could squeeze its own month label out of view; bars are now explicit dp heights with labels in their own row. The old category bars were all one colour. `ChartMath` was compiled and run with a real `kotlinc` (26 checks) and mutation-checked (3 mutants, all caught). **Unverified:** the Compose layout itself - no compile, no screenshot. Totals follow the app rules (SENT / RECEIVED only; UNKNOWN counts as neither). |
| 2026-10-20 | Theme-aware colours across Home, Transactions, Budgets, Reminders, Settings, Charts and Onboarding: new `MutedText` (onSurface at 60%) replaces all hardcoded `Color.Gray`; `Color.White` card surfaces now use `colorScheme.surface`; pastel fills (`#FFF3E0`, `#E8F5E9`, `#FFEBEE`, `#EDE7F6`, `#E3F2FD`) became 12% tints of the semantic colours; the `#E0E0E0`/`#EDEDF2` bar tracks and dividers are faint onSurface tints; `netColorFor` became `@Composable`. Left as is: the white dot on the balance-history line, the "BEST VALUE" label, the amber `#F57C00` and the category palette. | Light, Dark and AMOLED themes are offered, but white cards and pastel fills ignored them. A scripted check (tree-sitter) confirmed no theme read sits in a non-composable function or a Canvas/remember/LaunchedEffect lambda. **Unverified:** no compile and no screenshots; contrast in Dark and AMOLED has not been looked at on a device. |
| 2026-10-20 | Home and navigation: removed the Charts / Budgets / Reminders chips (same three destinations as the bottom bar), made "Recent activity" rows open the Transactions tab (they had `onClick = {}`), gave Budgets a wallet icon (Charts keeps the bar-chart icon) and raised nav labels from 10sp to 11sp. | The chips duplicated the nav bar and pushed content down; a row that looks tappable and does nothing reads as broken. Rows go to the list rather than a detail sheet because the detail dialog is private to `TransactionsScreen`. **Unverified:** no compile and no device run. |
| 2026-10-20 | Moving history to a new phone: the CSV written by "Export to CSV" can now be imported back. "Import bank statement" became "Import transactions (CSV)"; the file's header decides the path - this app's own export goes to the new `OwnCsv` / `OwnCsvImporter` (every column restored: merchant, category, note, tags, balance, needs-review, direction), anything else to `StatementImporter` exactly as before. Import is additive and skips rows already present, matched by account (via `BankSourceMatcher`), second, amount in paise and direction, with multiplicity counted - so importing twice, or on the phone the file came from, adds nothing, while two real same-amount payments in the same second both survive. `CsvExporter` now writes with a fixed US locale and appends a `Timestamp (ms)` column (exact time, safe across a time-zone change); older exports without it still import using Date + Time. Dialog and Settings text updated; the Restore confirmation now says it also replaces whatever the new phone has captured and points to CSV import for an add-only route. | The old CSV was documented as "not meant to be re-imported", and `StatementImporter` could not read it (no debit/credit or amount+type columns, and it splits on lines so a note with a line break breaks it); even if it could, its same-calendar-day amount check would have dropped genuine repeat payments. The JSON Backup & Restore already moves everything, but it deletes all current data first, which wipes anything a new phone captured before the restore. `OwnCsv` (parser, quoted multi-line fields, formula-guard undo, number/date/digit tolerance, dedupe key and plan) was compiled and run with a real `kotlinc` against the real `CsvExporter` output - 63 checks - and mutation-checked (7 mutants, all caught). Not covered by those tests: `OwnCsvImporter` (needs the Room DAO), the dialog and the launcher wiring - no compile and no device run. Limits: without the `Timestamp (ms)` column (older exports) times are read in the new phone's time zone; a file re-saved by a spreadsheet may lose that column's precision (falls back to Date + Time). Import is still Pro-gated like the other two, so a free user cannot move their history - a product decision left unchanged. |
| 2026-10-20 | Search redesign (approved in the 2026-10-12 brief): the field is focused with the keyboard up on open. With no query and no filter the screen shows an idle state (`SearchIdleState`): the existing Needs-review banner, recent searches (on-device `RecentSearchStore`, newest first, capped at 8, de-duplicated ignoring case, each removable, clearable, wiped by Delete all data), quick-filter chips (Sent, Received, Today, This week, This month and the 3 biggest spend categories this month) and "Browse all transactions". Once a query or filter is active it shows a result count above the existing totals. Matching now also covers category (display label or enum name, at least 2 characters) and EXACT amount - `340`, `₹340`, `Rs. 1,500`, `1,50,000`, `99.50` - while malformed grouping (`1,2,3`, `12,34`) is just text. Text matching is trimmed. Rules live in `SearchLogic`. | Opening Search used to drop the user into every transaction ever captured, which is what Transactions/History are for. "Contains" on amounts would make 340 find 1340 and 3400, hence exact. `SearchLogic` was compiled and run with a real `kotlinc` - 61 checks - and mutation-checked (6 mutants: 5 caught; the 6th removed a redundant `^` that `matchEntire` already enforces, so it does not change behaviour). A recent search is saved on the keyboard Search action and when a result is opened; the keyboard-focus call is guarded because it throws if the field is not on screen (no transactions yet). **Unverified:** the Compose screen (no compile, no device). Recent searches are not in the backup file, by design. |
| 2026-10-20 | PDF export (approved in the 2026-10-12 brief, rebuilt after the sandbox reset): a PDF button on the History screen exports the day, month or year being shown, built with the platform's `PdfDocument` (no library). A day or a month in the current or previous two calendar months is free; older periods and every full-year report need Pro (`PdfAccessPolicy`, `FREE_MONTHS = 3`; counted in calendar months, so on 1 November October, September and August are free). A free user sees a lock on the button for gated periods and gets the existing upgrade prompt, which replays the export after upgrading. An empty period shows "No transactions in ... to export" and never opens the file picker or the upgrade prompt. The file is saved through the system file picker and a snackbar offers "Open". Code is split into: pure data (`PdfModel`), pure paginating layout with a `TextMeasurer` (`PdfLayout`), a pure report builder (`PdfReportBuilder`), one money formatter (`PdfMoney`), and the thin Android `PdfReportWriter`. Content: summary, a month-by-month table for a year, spending by category, and a statement of every transaction, OLDEST first. Totals follow the app rules: needs-review rows count (marked `*`), UNKNOWN direction counts as neither spent nor received (listed, with a note). Text is plain: no emoji, `-` for minus, `...` for truncation, Indian digit grouping. | Table headers repeat on every page and a heading is never left alone at the bottom of a page; the gap above the heading is counted in the space reservation (the bug found in the earlier build's testing). The rupee sign is drawn only if the device font has it (`Paint.hasGlyph`), otherwise `Rs. `: that is one argument to `PdfMoney.format`. A pending export is stored as a string (`PdfPeriods`) so it survives the Activity being recreated while the file picker is open. The pure parts were compiled and run with a real `kotlinc` - 120 checks - and mutation-checked (12 mutants, all caught, including the heading-gap bug). The tests also found two real bugs before delivery: lakh/crore grouping was wrong, and a year table would have dropped a transaction dated after the phone's current month. **Unverified:** `PdfReportWriter` and the button/launcher wiring (no compile, no device); how the PDF looks; whether a real device font draws the rupee sign; the layout was tested with a fixed-width fake font, so real text widths may truncate a little differently. Very large years (thousands of rows) make a long PDF; not stress-tested on a device. |
| 2026-10-20 | `MonthRange.label()` now builds its `SimpleDateFormat` per call instead of sharing a cached one (the latent issue listed in the 2026-10-12 brief). | A cached `SimpleDateFormat` keeps the time zone and locale it was created with and is not thread-safe, so the month label could be wrong after the device's time zone or language changed while the app process was alive; `DayRange` already did it this way. **Unverified:** no compile and no device; the change is mechanical. |
| 2026-10-20 | Rewarded ads, two uses (new `AdUnits`, `RewardedAdManager`, `RewardLogic`, `RewardStore`, `RewardDialogs`). (1) MONTHLY UNLOCK: a free user who taps CSV export or CSV import can instead watch one rewarded ad and use that action once in the calendar month; one shared unlock for both, spent only when the export or import actually completes (a cancelled file picker keeps it). A second try in the same month says it is used up until the 1st. Backup & Restore and older/yearly PDFs stay Pro-only. (2) DAILY AD-FREE PASS: after Search has been opened more than 4 times in a day, a free user is offered, at most once a day and only when an ad is ready, one ad for a banner-free day; declining is not followed up until tomorrow. Both only load with consent (`canRequestAds`), never for Pro, and the reward is granted only after the ad is closed having been watched (AdMob reports "earned" while the ad is still showing, so acting then would open a file picker behind it). The two CSV rows in Settings are now shown to free users when rewards are available (this reverses the 2026-09-02 "fully hidden for free users" choice for those two rows only), with a subtitle saying whether the unlock is available, taken, or needs an ad. | Asked for by the owner: let free users use Pro import/export once a month for an ad, and ask heavy Search users to watch one. The rewarded format is opt-in, which AdMob requires, and the ad length is the advertiser's - it cannot be set to 5-6 seconds, so no dialog promises a length. The Search offer is optional rather than a wall: gating a core free feature behind an ad was not built. The 'reward' for the Search offer is a banner-free day, a real benefit, rather than 'not being asked again'. `RewardLogic` (rules, clock handling) was compiled and run with a real `kotlinc` - 47 checks - and mutation-checked (8 mutants, all caught). Limits, stated plainly: there is no server, so the counters live in SharedPreferences and are NOT tamper-proof - clearing app data or setting the clock far back gives another unlock; a clock set back up to a month/2 days is ignored by remembering the latest month/day seen, and a clock jumped far ahead cannot freeze the allowance. The counters are not cleared by Delete all data, so that cannot be used as a reset. **Unverified:** no compile, no device; the rewarded ad has never been loaded (the earlier banner got HTTP 403 on the real unit while it propagated); the dialogs and the Settings rows have not been seen. |
| 2026-10-20 | Ad unit IDs moved into `AdUnits`. Debug builds now use Google's TEST banner and rewarded units by default (`USE_TEST_ADS_IN_DEBUG = true`); release builds use the real banner unit and the rewarded unit once its ID is pasted into `AdUnits.REWARDED`. While that constant is empty the rewarded features switch themselves off in release builds. | Before this, every build - including development phones - loaded the live banner unit, and tapping your own live ads is the usual way to get an AdMob account flagged for invalid activity. **Side effect to know about:** a debug build no longer shows whether the REAL banner unit is filling; to check that, set the flag to false briefly and do not tap the ad, or look at a release build. **To switch rewarded ads on for real:** create a Rewarded ad unit in AdMob under the same app, paste its ID into `AdUnits.REWARDED`, and ship. |
| 2026-10-21 | AdMob units: the rewarded unit `ca-app-pub-8712457399917631/9021300774` is now set in `AdUnits.REWARDED`, so the rewarded features (monthly CSV unlock, Search ad-free-day offer) are ON in release builds, and the two CSV rows now show for free users there. A native advanced unit `ca-app-pub-8712457399917631/2912644265` is used on the Search screen only (`SearchNativeAd`): a bounded card at the bottom of the idle state, below the recent searches, quick filters and "Browse all transactions" with a 28dp gap, with an always-visible "Ad" badge, the AdChoices corner left clear, every shown asset registered on the `NativeAdView` and a MediaView always present, destroyed when the card leaves the screen, taking no space until an ad has loaded. It is not shown in search results, so it cannot be mistaken for a transaction. It follows the same rule as the banner (free user, consent resolved, not in an ad-free day) and the ad-free-day offer now says "banner and sponsored cards". Debug builds still use Google's test units (banner, rewarded and native `.../2247696110`). The manifest app ID `ca-app-pub-8712457399917631~5914829708` was checked against the one supplied and matches; the SDK (play-services-ads 23.6.0) is initialised after UMP consent in `ConsentManager`. | Requested by the owner. Native ads are only safe in a finance app if they cannot pass for content and cannot be tapped by accident, hence the position, the badge and the spacing. One native load per time the Search screen opens, so request volume follows Search use. **Unverified:** no compile and no device; none of the three real units has been seen filling (the banner returned HTTP 403 earlier while its unit propagated, and new units can do the same); the card is built in code, so how it looks in dark mode and with a real creative is unseen. |
| 2026-10-21 | The "Transfer" problem, decided by the usual budgeting-app convention. (1) `BudgetPolicy`: Transfer cannot have a monthly limit - it is not listed on the Budgets screen (with a one-line note), is ignored in "budgets to watch" on Home (so an old Transfer budget stops showing) and never raises a budget warning; it still appears in the transaction list, Charts and report totals. (2) `Categorizer`: Transfer now needs explicit wording (`transfer`, `neft`, `imps`, `rtgs`, `own account`). The old keywords `upi`, `sent to` and `received from` are gone: they are in nearly every UPI message, so any payment to a merchant the keyword lists did not know became a Transfer. An unrecognised payment is now `Other`, which the user can change by hand. (3) Keywords of four characters or fewer match whole words only; `foodpanda`, `jiomart` and `jiofiber` were added so those brands still match. | A ₹3,03,196 transfer showed against a ₹30,000 limit because Transfer was both a budgetable category and a catch-all. The new test suite fails 18 of its 43 categorizer checks against the old code, including "Ravi Kumar" -> Bills (`vi ` matched inside "Ravi "), "Dinesh" -> Food (`dine`), "Coca-Cola" -> Travel (`ola`) and every plain UPI payment -> Transfer. **Not changed:** rows already stored as Transfer stay Transfer - the original message text is not kept, so they cannot be re-evaluated - and the user can re-categorise them by hand; manual categories are never overridden. Charts and PDF totals still count Transfer as spending ("Spent" is every SENT row), so Budgets and Home can now differ from those totals by the Transfer amount, deliberately. |
| 2026-10-21 | Unit tests added under `app/src/test` (JUnit 4, 7 test classes): `ChartMath`, `OwnCsv` + `CsvExporter` round trip, `SearchLogic`, the PDF layout/builder/money/policy, `RewardLogic`, `Categorizer`, `BudgetPolicy`. No Gradle change was needed: `testImplementation "junit:junit:4.13.2"` was already in `app/build.gradle`. Run with `./gradlew testDebugUnitTest`. CI is NOT changed and does not run them (the workflow only runs `assembleDebug`, `bundleRelease` and `assembleRelease`); adding a test step to the workflow is left to the owner. | These are the checks used throughout the 2026-10-20 session, kept so they are not lost. Before delivery they were compiled and run with a real `kotlinc` against stand-ins for the Room types and JUnit, and mutation-checked (deliberately breaking the code made them fail). **Not yet run by Gradle:** that needs the Android toolchain, which is not available here, so a test that depends on the real Android/Room/Kotlin setup could fail on the first real run. Tests use the device's default time zone and locale for dates; they are written to be independent of both, but this has only been exercised in this environment's zone. |
| 2026-10-22 | CSV export fixed and extended. Fixes: (1) all three file writers (CSV, PDF, backup) now open the destination with mode "wt" (`FileWrite.openForRewrite`), because on Android 10+ the default mode "w" no longer guarantees truncation, so saving over an existing file could leave the old file's tail on the new one and corrupt it while the app reported success; (2) the CSV is written as UTF-8 WITH a byte-order mark and CRLF line endings, so Excel on Windows shows Hindi and accented names correctly and Notepad shows separate rows (the importer already accepted a BOM and CRLF); (3) a bare carriage return in a field is now quoted, so one transaction can no longer split into two rows; (4) the last column is the exact time in epoch SECONDS (`Timestamp (s)`, ten digits) instead of milliseconds, which Excel displayed as `1.76E+12`, and the importer reads it, while files with the older `Timestamp (ms)` column still import; (5) the file name uses fixed US formatting and a Gregorian calendar, so a phone set to a Thai or Arabic locale cannot produce year 2569 or non-ASCII digits (the backup file name too); (6) an empty history now says "No transactions to export yet" before opening the picker or an ad. Additions: a `Signed Amount` column (negative for sent, positive for received, blank for unknown, so a plain SUM is the net), the category by display name ("Food & Dining"; the importer maps it back), and CSV export for just the day, month or year shown on the History screen, which now has one Export button opening a PDF/CSV menu. After saving, the snackbar offers Open, as for PDF. CSV uses the same Pro / monthly-rewarded-ad rule as before. | Found by reading the export path end to end; none of it could be reproduced on a device here. The truncation problem is a documented Android 10 behaviour change; the Excel symptoms (garbled non-Latin text, scientific notation) are the standard failure modes of a BOM-less file with a 13-digit number. Covered by new JVM tests (`CsvExporterTest`, plus the `OwnCsv` tests) and 9 deliberate-break checks, all caught. **Unverified:** no compile, no device; "wt" on every storage provider (a provider that rejects it falls back to "w"); the Export menu layout; how the file looks in a real Excel or Sheets. Other code that reads years from the default-locale calendar (PDF period ranges, month maths) was not hardened against non-Gregorian locales; it is unverified whether Android can return such a calendar there. |
| 2026-10-22 | Small quality items from the 2026-10-21 audit. In-app Privacy policy row (Settings > Support) opening `https://gauravkumarit8.github.io/privacy-policy.html`. Onboarding now says "Your transactions never leave your phone" instead of "Nothing leaves your phone" (free users also load Google ads). Stable keys on the transaction, reminder, budget and category lists. The three icon buttons on the account-balance cards are 48dp instead of 32dp. The donut, the daily chart and each trend month have text descriptions for TalkBack. Room now exports its schema (`exportSchema = true` plus the `room.schemaLocation` KSP argument); after the first build, commit `app/schemas/`. The unused Vico chart dependency was removed. `.gitignore` now blocks `*.apk`, `*.aab`, `*.ap_` and `*.patch`. | None of these changes behaviour. Keys matter because without them Compose matches rows by position, so after an edit or delete a row can briefly carry the wrong state. Room can only test a migration against schema files, and exporting them from now on is what makes that possible later (older versions' schemas cannot be recreated). **Unverified:** no compile; the KSP block is the standard Groovy form from the Room documentation but has not been built here, so if the first build fails with a message about `ksp` or `schemaLocation`, that block is the place to look. Not changed: files already in git history (the repo is ~88 MB because APKs were once committed) and the two `.patch` files still tracked on `main`. |
| 2026-10-22 | Merchant category rules. When a user changes a transaction's category and the merchant can be identified, a follow-up asks "Always use <category>?": "Yes, all" re-categorises every other transaction from that merchant and stores a rule so future captures get it; "Just this one" saves only this row; tapping outside returns to editing. It is not asked when the category did not change, when the merchant is blank or only numbers/generic words ("UPI 482913"), or when a rule already says the same. Rules apply at capture (`TransactionIngestor`, after parsing and before the duplicate check), are listed with a remove button in Settings > Category rules, are included in the JSON backup (`categoryRules`, optional so older backups still restore) and are wiped by Delete all data. The merchant key is the whole normalised name (all meaningful words, any script), deliberately NOT `MerchantMatcher.canonicalKey`, which keeps only the first word: that is fine for spotting subscriptions (amounts must also agree) but would let a rule for "Ravi Kumar" re-label "Ravi Shankar". Cost: "SWIGGY BANGALORE" and "SWIGGY" are separate merchants. If the merchant is renamed in the same edit, rules are stored under both the new and the original name, because the parser will keep reading the original from future notifications. Stored in SharedPreferences, so no Room migration; one new DAO query (`updateCategoryForIds`, batches of 500). | Makes the Transfer change usable: old rows keep their old label, and without this each one needed a hand edit. `CategoryRules` (keys, lookup, cap of 500, which rows change, when to ask, storage format) was compiled and run with a real `kotlinc` - 48 checks - and mutation-checked (7 mutants, all caught, including the first-word-only key). Not covered by tests: `CategoryRuleStore`/`CategoryRuleActions` (need Android and Room), the dialogs and the Settings row; no compile and no device. Not done: rules are not applied to rows imported from a CSV/bank statement, and removing a rule does not revert rows it already changed (the dialog says so). |
| 2026-10-24 | The in-app Privacy policy link now opens `https://grvthakur.bid/expense-tracker/privacy-policy.html`, and Settings > Support gained a "Contact support" row that opens the user's mail app addressed to the support address published in the policy (`gaurav954624@gmail.com`). | The link added on 2026-10-22 pointed at `gauravkumarit8.github.io/privacy-policy.html`, taken from an earlier note rather than tested. The site has moved: that GitHub address now redirects to the `grvthakur.bid` domain, where the policy actually lives under `/expense-tracker/`, so the old link was very probably dead. Fetched and confirmed: the new policy and landing page load. **Still on the old address, outside this repo:** the live landing page's footer link, its canonical and `og:url` tags, and the Play Console Website and Privacy Policy fields (the listing still shows `github.io/Expense-Tracker/...`); this repo's own `docs/` folder (an older copy of the site) also still uses the old address. **Unverified:** no compile; whether the mail app opens on a device with no default mail client (the failure is caught and does nothing). |
| 2026-10-24 | UI fixes from the owner's device screenshots (build 0.1.19). (1) Transactions screen: the Net and Sent cards were cut off ("-₹1,48,341…", "₹1,53,31…"); amounts from one lakh up now show compactly ("-₹1.48 L", "₹1.53 L", crores as "Cr") via the new `formatInrCompact`; smaller amounts are unchanged. (2) Home: the hero card is red, not green, when the month's net is negative. (3) Charts: the daily-spending bars were green (reads as income) while "Spent" is red in the summary and the trend; they are now red, the busiest day in full red. (4) The banner now has 14dp of empty space under it, so its tap area no longer touches the navigation bar; in the screenshots a large blue "Open" button sat directly on the nav icons, which invites accidental clicks and AdMob counts those against the account. (5) The search box placeholder wrapped onto two lines; it is shorter and single-line. (6) Pro wording: the Settings row and the upgrade dialog now say what Pro includes (ad-free, backup and restore, unlimited CSV import/export, PDF for any period) instead of "CSV export and more, ad-free, no lending upsells", and no longer claim that "no data ever leaves your device" (free users load Google ads). | `formatInrCompact` and its sign handling were compiled and run with a real `kotlinc` (15 checks, 5 mutants all caught); the test also caught an inconsistency before delivery - `formatInr` puts a minus after the rupee sign ("₹-59.00") - so the compact version always puts it in front. **Unverified:** no compile and no device for the layout changes. **Left alone:** the green budget prediction ("On track to cross…") is working: with 24 of 31 days gone it appears only for a budget that is between 77% and 100% used, and none of the owner's budgets were in that range; the Upcoming bills list correctly shows the next due date, so two SIPs due on the 21st and 22nd still appear after those days. |
| 2026-10-25 | First-run experience and Search/amount changes, prompted by Play KPIs (28 days to 22 Oct: about 53 acquired, about 48 lost, 60 total installs, 17-20 still active) and the owner's feedback. (1) Home shows a `FirstRunCard` until the first transaction exists: whether notification access is on (with a button if not), what to expect and how soon, that tracking starts from install and past transactions are not read, a clearly labelled example row, an "Import older history (bank CSV)" button (same Pro / monthly-ad rule as Settings), "Add one yourself" and "Alerts not showing up?" (opens Settings, where Capture status lives). The example is drawn on screen only, never written to the database. It waits for the database to answer (`transactionsLoaded`), because the list used to start as an empty placeholder and the card would have flashed on every launch for existing users. (2) New rule `AdGate`: no banner, no Search sponsored card and no Settings banner until at least one transaction exists, as well as the existing conditions (not Pro, consent resolved, not an ad-free day); one value (`adsAllowed`) now drives all three. Rewarded ads are unaffected. (3) Onboarding's welcome page now says tracking starts from setup and past transactions are not read. (4) Search no longer opens the keyboard by itself (this reverses the 2026-10-20 "auto-focus" decision): it covered the recent searches, filters and sponsored card. (5) A banner now sits under the Search RESULTS list, only while a list of results is on screen: never on the idle screen and never on "no results" (AdMob does not allow ads on empty screens); the list takes the remaining space so the banner is always visible. (6) The Transactions summary shows FULL amounts: Net, Sent and Received stay on one row while their full values fit, otherwise Net takes its own row and Sent/Received share the next (measured against the real width, not a character count); each value also shrinks a point at a time down to 12sp, and only if it still cannot fit does it fall back to the compact "₹1.54 L" form, never a truncated number (`FitAmountText`). | Play's KPIs suggested most installs leave within days while ad spend was not the bottleneck; the likeliest in-app causes are an empty first screen with no explanation and an ad above the navigation bar before the app has shown any value. These are hypotheses: the data cannot say which cause dominates, and retention data was unavailable in Play Console. `AdGate` was compiled and run with a real `kotlinc` (25 checks, 4 mutants all caught). **Unverified:** no compile and no device for any of the layout work; the `TextMeasurer` calls and the local composable inside `BoxWithConstraints` are standard Compose but have not been built here; whether the one-row/two-row switch happens at the width intended. An ordering check over `MainActivity` found no variable used before its declaration. |
| 2026-10-26 | First-run backfill from the notification shade. The first time the notification listener connects, `NotificationCaptureService.readAlertsAlreadyInShade()` runs the notifications already in the shade (`activeNotifications`) through `onNotificationPosted`, i.e. exactly the same finance filter, parser, rule lookup and duplicate check as a live alert. It runs once (a yes/no flag in `CaptureHealthStore`, set BEFORE reading so a failure cannot repeat on every reconnect), each notification is guarded so one bad one cannot stop the rest or the connection, and the flag deliberately survives "Delete all data" so old alerts still in the shade do not flow back in after a wipe. Transactions get the notification's own post time, so they are dated correctly. | A listener only hears alerts posted after it connects, so a new user with bank alerts already waiting, unread, still met an empty app: Play showed 19 first opens from 59 acquisitions and most installs gone within days. With this, those alerts become the first transactions within seconds and the first-run card disappears. Uses the same permission and the same filter as live capture; nothing outside bank/UPI/SMS-app notifications is read. **Not tested:** there is no pure logic to unit-test (it is a call into the Android listener API), no compile and no device; whether a given phone maker's system returns the shade's notifications to a listener at connect time is unverified, and on some it may return fewer. Any budget or unusual-spend alerts that fire for old transactions on that first read are possible but unlikely on a brand-new install, which has no budgets or history yet. |
| 2026-10-26 | Alert parsing for banks other than Central Bank (owner: "except CBI, other banks' alerts are not getting fetched"). Tested first against a corpus of 48 alerts in the styles of HDFC, ICICI, SBI, Axis, Kotak, Central Bank, Bank of Baroda, PNB, Canara, Union, Indian Bank, IDFC, Yes Bank and Slice, plus look-alikes that must be rejected. Before the change 21 of 44 failed; amounts and directions mostly parsed, but (1) merchants came out empty for most banks, so alerts showed as "Unknown", and some came out WRONG (the helpline number in "SMS BLOCK 123 to 9215676766" was taken as the merchant); (2) direction was missed for "Dr." / "Cr." (Bank of Baroda), "a debit of" (IDFC) and "has been used for a transaction" (ICICI card), giving 0.00 rows; (3) loan offers ("Get instant loan ... credited to your account") were recorded as real income - one as ₹5,00,000 received; (4) balance and notice messages became the "+₹0.00 Unknown, Needs review" rows seen on the owner's phone; (5) real UPI AutoPay debits were dropped because the word `mandate` was blanket-excluded, while pre-debit notices ("will be debited on ...") were counted as real debits. Changes: new `MerchantExtractor` (UPI reference `UPI/P2M/ref/NAME`, UPI IDs, "trf to", "towards", "; NAME credited", "at NAME"; used only when the per-bank pattern gave nothing or junk, so banks whose patterns already work are untouched; never a phone or reference number); direction also recognises `Dr.`/`Cr.`, `debit of`/`credit of`/`debit alert`/`credit alert`, `used for/at`, `swiped` ("debit card" and "credit card" deliberately do not count); when a bank's pattern finds no amount, the first rupee figure not labelled balance/limit/due is used; a message with NO debit/credit wording is now dropped unless it is plainly a card/ATM/POS transaction with an amount (it used to always become a review row); `bank_patterns.json` version +1: promo phrases (pre-approved, apply now, instant loan, loan offer, congratulations, eligible for), future-tense and pre-debit phrases (will be debited / credited, pre-debit, to be debited) and specific mandate notices (created, registered, approved, request, revoked, paused) are excluded, and the blanket `mandate` exclusion is removed so real AutoPay debits are captured; `CENTBK` added to the Central Bank sender list; `TransactionParser` can now be built from a config, so it is testable without Android. | The corpus and 4 more test groups are committed as JUnit tests (`TransactionParserTest` runs the real `bank_patterns.json`; `MerchantExtractorTest`), and were compiled and run with a real `kotlinc`: 48/48 alerts and 4 test methods pass, and 9 deliberate breakages (no Dr/Cr, no "used for", unknown-direction kept, amount context ignored, no extraction, junk-digit rule off, promo or pre-debit exclusions removed, "credit of" removed) were each caught after adding one missing test. **Important limits:** the alerts are CONSTRUCTED from the templates I know, not copied from real customers, so a bank's real wording may differ; `TransactionParserTest` itself (which loads the JSON with kotlinx.serialization) could not be run here, only the same corpus through an equivalent harness. Rows already stored as "Unknown" are not corrected. A payment TO a credit card ("Payment of Rs X received towards your card") still reads as income; that ambiguity is not resolved. **To verify on a phone:** let real alerts from the affected banks arrive and check merchant, direction and amount; send any that are wrong (mask account numbers and names) and add them to `BankAlertCorpus`. |
| 2026-10-31 | Account balance no longer freezes after a manual edit (owner: "after manually editing the balance, from next time it does not update automatically"). Cause: `ChartsScreen` let any manual figure win over auto-detected ones forever (`ManualBalanceStore` doc said so on purpose). Now `BalanceMerge.resolve` (new, pure) shows whichever is NEWER per account: a typed figure holds until the next captured alert that carries a balance, then the card follows the bank again; an alert older than the edit never overrides it; a tie goes to the typed figure; hidden cards and route-prefix variants (JD-/JK-) behave as before. The edit's timestamp is the time of the edit, the alert's is the transaction time. Cards that auto takes back show no "(manual)" tag; the manual entries stay in the history chart. | Compiled on kotlinc 1.3 with `BalanceMergeTest` (14 checks incl. the exact bug, ties, older-alert, route variants, hidden). Mutation-checked: dropping the newer-alert rule, always-manual, and tie-break change each fail a test. NOT run on a device or Gradle; ChartsScreen wiring is syntax-checked only. Limit: an alert with no balance in it cannot replace a typed figure. |
| 2026-10-31 | Free CSV export/import uses per month raised from 1 to 4 (`RewardLogic.MONTHLY_UNLOCK_LIMIT`). Each use still needs its own rewarded ad (watch ad, action runs, use is counted, next use needs a new ad); the ad-then-cancelled case counts nothing. State gets a use counter (`uses_in_month`); `RewardLogic.fromStored` migrates state saved by 0.1.x with one use a month: a stored used month counts as 1 use and an earned==used (already spent) state is not a free unspent unlock, so upgrading never hands out an extra use. Hint line, dialog and comments now say "N of 4 free uses left". Clock-change tolerance, Pro behaviour and "Delete all data" not clearing the counter are unchanged. Store listing / policy text that says "once a month" must be updated by the owner. | `RewardLogicTest` rewritten for 4 uses (70 checks: full lifecycle, month and year rollover, clock back, legacy migration). Mutation-checked: limit back to 1, spend not clearing the pending ad, legacy migration removed, wrong increment each fail. NOT run on a device; the rewarded flow itself is still unseen on real ad fills. |
| 2026-10-31 | Retention pack, aimed at why people uninstall (Play: about nine in ten recent installers gone). (1) **Tap to open**: none of the five notification builders had a content intent, so tapping a bill reminder, budget warning, unusual-spend, price-change or check-in notification did nothing; all now open the app (`NotificationIntents.openApp`, CLEAR_TOP + SINGLE_TOP, immutable). (2) **Notification permission**: Android 13+ drops notifications until allowed, and the app only asked when the Reminders tab was opened, so budget warnings (the main promise of Budgets) never showed for anyone who skipped that tab. Now it also asks when the Budgets tab is opened and when a notification toggle is switched on; nothing visible if already allowed. (3) **Weekly summary** (new, OFF by default, opt-in): Sunday about 7 PM, last 7 days vs the 7 before: total spent, top category (Transfer excluded), % change (under 10% reads "about the same"); no message at all for a week with no transactions; never twice within 6 days; own channel; Settings toggle "Weekly summary"; a one-time Home card offers it after 3 transactions (answer either way = never shown again). `WeeklyDigest`, `WeeklyDigestStore`, `WeeklyDigestWorker/Scheduler`, `HomeNoticeCards`. Not cleared by Delete all data (preference only). (4) **Capture-stopped card** on Home: shown only when the app has auto-captured before (`ReviewPromptStore.capturedCount` > 0) and notification access is now off, so a phone that reset the permission no longer just looks broken; a user who never enabled access is not nagged. (5) Review prompt now eligible after 3 auto-captured transactions (was 5), same 90-day gap and 3-ask cap, to get the first ratings sooner (listing shows none). | `WeeklyDigestTest` (41 checks: window edges, previous-week edge, Transfer, ties, 10% boundary, empty week, double-send guard, clock set back, invite/warning rules, review thresholds) compiled on kotlinc 1.3 and mutation-checked 9 ways (each broken rule fails a test). Syntax-checked all 17 changed files (tree-sitter), declaration order checked in MainActivity. NOT built with Gradle, NOT run on a device: the worker, the schedule (WorkManager timing is at the OS's discretion), the notification tap, the permission prompt, both Home cards and the Settings row are unseen. Weekly summary uses the placeholder notification icon like the others. |
| 2026-10-31 | Friendly bank names (known rough edge: codes like JK-CENTBK-T on the balance cards and in the list). `BankNames.friendly` maps the sender codes the parser already recognises (bank_patterns.json) to names ("Central Bank of India", "HDFC Bank", "State Bank of India", "SBI Card", "Slice" ...). DISPLAY ONLY: stored data, grouping (`BankSourceMatcher.accountKey`), CSV/PDF/backup and the edit dialog keep the raw code, so nothing about de-duplication or round trips changes. Conservative: an unknown code is shown unchanged; only code-shaped values (no spaces) are renamed, so a label the user typed ("SBI Savings", "Cash") is never replaced; most specific prefix first (SBICRD before SBI). Used on balance cards (title, remove dialog, history dialog, accessibility text), transaction row, transaction detail, and search also matches the friendly name (typing "Central Bank" finds those rows). Two codes of the same bank show the same name; it is a best-effort table, extend `PREFIXES` as real senders turn up. | `BankNamesMonthPaceTest` (17 BankNames checks) compiled on kotlinc 1.3, mutation-checked (order swap, no code-shape guard, returning the key instead of the source each fail a test). UI wiring syntax-checked only; NOT built with Gradle or seen on a device. |
| 2026-10-31 | "This month's pace" card on Home, under the hero card: projected month-end spend (spent so far / days passed x days in month), comparison with LAST month's full spend (under 10% reads "about the same"), and, only when budgets exist, either a safe amount per day to stay inside them, "X over your budgets" or "budgets used up". Rules in `MonthPace` (pure). The projection is a straight line, so it is hidden before day 5 (one rent payment would make it meaningless) and when nothing is spent; the budget line can show early. Uses the same "spent" as the hero card (all sent money, including transfers), while the budget part counts only budgeted categories (Transfer is not budgetable). Card is not shown when there is nothing honest to say. FAB-covers-last-row gap from section 8 of the brief: lists already carry 96dp bottom padding (Transactions, History, Reminders, Home), so no change was needed. | 30 `MonthPace` checks in `BankNamesMonthPaceTest` (projection, day-5 cut-off, February, last-day, vs last month, budget left / over / exactly used up, wording, day 0, bad days-in-month) mutation-checked 6 ways. Dashboard wiring syntax-checked only; NOT built or seen on a device. Limit: the projection ignores salary dates and one-off big payments. |
| 2026-12 | "Everything goes to Unknown/Other", plus dismissible and editable Home cards (owner request after seeing build with the pace and salary cards). CATEGORIES: (1) the keyword list was about 90 words; it is now several hundred Indian merchants and terms (chai, paan, kirana, namma yatri, petrol pump, LIC, rent, medical store, and so on), and the rule ORDER changed so the generic shopping words (store, shop, mall) come last - "Sharma Medical Store" is Health, "General Store" Groceries, "YouTube Premium" Entertainment (before Bills); several risky keywords were removed after review (metro, ration, mandi, atta, district, steam, sweet, health); (2) `PersonDetector`: a payment to what looks like a person (2-3 plain-letter words, none a business word, at least one common Indian first name or surname, or a phone number used as a UPI ID) is Transfer, not Other - deliberately conservative, so an unknown brand like "Blue Tokai" stays Other; (3) at capture, a payment that would still be Other reuses the category that same merchant (ignoring case) was last given (`TransactionDao.latestCategoryFor`, no schema change); a category chosen by a rule, a keyword or the person check is never overridden, so an old wrong guess is not copied forward; (4) Home card "Sort your Other spending" (shown only when at least 5 payments, at least Rs500 and at least 25% of the last 90 days' spending are in Other and at least one merchant can be named) opens `SortOtherDialog`: the 8 biggest merchants with one tap per category, which re-categorises that merchant's payments and stores a category rule (listed and removable in Settings > Category rules). HOME CARDS: the month-pace, salary and Sort-Other cards each have a close button with an Undo snackbar; Settings > Home screen has a switch per card to bring one back; the salary card has a pencil to set the salary amount and the day it arrived (date picker, validated; also reachable from Settings, and it makes the card available before automatic detection has enough history), with "Use automatic detection instead" to undo; spending is counted from the entered day. The entered salary and the hidden flags are stored on the phone (`HomeCardStore`) and wiped by Delete all data; they are not in the backup file. | Before: on the owner's phone every new payment landed in "Other" (Budgets showed Other as the biggest and over budget), a side effect of the earlier decision to stop calling unknown UPI payments Transfer. The new logic (`Categorizer` rules and person rule, `PersonDetector`, `OtherSpend`, `HomeCards`) is covered by JUnit tests and was compiled and run with a real `kotlinc` (about 190 checks across the Categorizer, person, Other-spend and home-card tests) and mutation-checked (10 deliberate breakages, all caught). The category-remembering query, the dialogs, the cards and the Settings section are NOT covered by tests (they need Room and Compose) and have not been compiled or run on a device; an ordering check found no variable used before its declaration in `MainActivity`. Limits: payments with no merchant name (for example some Central Bank alerts that parse with no merchant) cannot be grouped, so they never appear in Sort Other; the name list is not exhaustive, so some people's names will stay Other; "Transfer" is excluded from budgets, so a payment to a person never counts against a category budget (the earlier agreed behaviour).
| 2026-12-14 | A card issuer's bill payment receipt is ignored; the daily chart scale ignores one outlier day (bar drawn cut); the add button hides while scrolling down | The receipt was counted as income; one large day flattened the chart; the button covered amounts. Verified by logic tests and static checks only: not built or seen on a device, card wording taken from constructed alerts, rows already saved as income are not removed |
| 2026-12-14 | Optional password on backup export (PBKDF2-SHA256 600k, AES-256-GCM, .etbackup); restore detects it and asks | Backups were readable by anyone holding the file. Crypto covered by tests on a desktop JVM; the dialogs, file picker and speed on a phone are not verified |
| 2026-12-15 | Refunds: a received alert with refund or reversal wording is tagged `refund`; totals take it off an earlier payment to the same merchant (60 days) and do not count it as income. No schema change; removing the tag undoes it | Refunds inflated both spending and income. Matching covered by tests; not built or seen on a device, refund wording from constructed alerts, rows saved earlier are not tagged |
| 2026-12-16 | A payment of a credit card bill (biller name such as "HDFC Bank Credit Card" or "SBI Card", or the words "credit card bill / payment") is categorised Transfer, not Bills | The card's own purchases are the spending, so the bill counted twice in budgets. Transfer is still included in the Spent totals (only budgets skip it). Checked by logic tests; CRED stays Bills; rows already saved are not changed; not built |
| 2026-12-16 | Hindi, first stage: 194 plain UI texts moved to strings.xml with a Hindi version in values-hi (also app name and widget text); the app follows the phone language and appears in Android 13+ per-app language settings (locales_config.xml). StringsParityTest fails if a string lacks a Hindi version | Hindi missing from release lint would fail assembleRelease, hence the test. Still English: texts with built-in numbers or names, snackbar messages, category names, notifications, widget, PDF, conditional subtitles, ads consent. Hindi wording is mine and needs a native read; not built, not seen on a device |

---

## 9. How to Update This Doc

Every PR/commit that changes architecture, adds a dependency, changes a
permission, or resolves/adds an Open Item should update the relevant section
above **in the same commit**. Treat this file as the single source of truth
above code comments — code comments should point back here (`see
REQUIREMENTS.md ยงX`) rather than duplicating the reasoning.

---

## 10. Play Store Submission Readiness (added 2026-09-04)

Researched live (web search) rather than from training memory, since Play
policy changes frequently and this app's history already includes one
policy-driven rewrite (the SMS-permission removal, ยง2.12). Current as of
**2026-09-04** — re-verify anything time-sensitive before actually
submitting, especially the dated items below.

### 10.1 Blockers — must resolve before this app can go live

- [ ] **Target API level is behind the current requirement.** As of
      **August 31, 2026** (already past as of this writing), Google Play
      requires *new* app submissions to target **Android 16 (API level
      36)**. This project currently targets **API 35** (ยง5 Dependency
      Manifest / build.gradle). A one-time extension to **November 1,
      2026** can be requested in Play Console if needed, but the app
      cannot be submitted as-is. Bumping `compileSdk`/`targetSdk` to 36
      needs **AGP โ‰ฅ 8.9.0** (current: 8.5.2) and very likely a matching
      Gradle bump (current: 8.7) — this is realistically **another
      coordinated dependency bump**, the same category of work as the
      Kotlin 2.3.20/Room 2.8.4/AGP 8.5.2 bump already done for Play
      Billing/AdMob. Budget real time for this; don't treat it as a
      one-line manifest edit. Test a full click-through after, same as
      last time.
- [ ] **Closed testing requirement for new personal developer accounts.**
      If the Play Console developer account used to publish this app is a
      **personal account created after November 13, 2023**, Google
      requires a closed test with **at least 12 testers opted in
      continuously for 14 days** before production access can even be
      *applied for* — this is a hard gate with no way around it short of
      using an organization account (which requires a legal business
      entity + D-U-N-S number and is exempt). This is a **timeline
      blocker, not a technical one**: budget at least 2 weeks, plus time
      to actually recruit 12 people who will open the app repeatedly
      during that window — Google's 2026 enforcement reportedly checks
      genuine engagement, not just opt-in count. Start this track early;
      it can run in parallel with other prep, not after it.
- [ ] **Release signing keystore + a tested release build** — per
      existing Open Items, only ever built debug so far. A release build
      with R8/ProGuard can behave differently (obfuscation breaking
      reflection-based libraries, resource shrinking removing something
      used only via reflection/name lookup) — test thoroughly, don't
      assume "debug worked" implies "release works."
- [ ] **Privacy Policy page** — mandatory, must be a real hosted URL (not
      a placeholder), and its content must **match the Data Safety form
      answers exactly**. Per current guidance, mismatches between the two
      are a common rejection/enforcement trigger — generate both from the
      same source facts rather than writing them independently.
- [ ] **Data Safety form** — must be completed accurately for every data
      category the app (and its SDKs) actually touch. For this app that
      includes: financial transaction data (on-device only, disclose that
      clearly), advertising/device identifiers (via AdMob), purchase
      history (via Play Billing). Google's stated enforcement approach
      cross-references declared answers against what the shipped APK
      actually does, including bundled SDK behavior — this is not a
      box-ticking formality with low consequences for getting it wrong.
- [ ] **AdMob real App ID + ad unit IDs** — currently test IDs (ยง2.18);
      shipping test IDs means the app publishes fine but earns nothing.
      Not a rejection risk, but effectively a launch blocker for the
      business reason the ads exist at all.
- [ ] **Play Billing subscription products** must exist in Play Console
      with the exact IDs already referenced in code
      (`expense_tracker_pro_monthly`, `expense_tracker_pro_yearly`), and
      the app needs to reach at least Internal Testing with a License
      Tester account added before Billing can be exercised at all (ยง2.17).

### 10.2 Researched and corrected: Notification Listener does *not* need the SMS-style Permissions Declaration Form

REQUIREMENTS.md's Open Items previously assumed a "Permissions Declaration
Form for Notification Listener access" would be needed (ยง7, pre-existing
item). Based on current Play Console documentation, **this appears to be
incorrect** — the Permissions Declaration Form process is specifically
enumerated for a fixed set of permissions: SMS/Call Log, Accessibility
Service, `QUERY_ALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`, background
location, exact alarms, full-screen intent, and (from 2027) broad Contacts
access. `BIND_NOTIFICATION_LISTENER_SERVICE` — the permission this app's
`NotificationCaptureService` declares — was not found in that enumerated
list in current documentation, and real published apps use this exact
pattern (a Kotlin/Flutter expense-tracker reading bank notification alerts
via `NotificationListenerService`, and a Wear OS companion app doing the
same for a specific bank, both found during this research) without it
being described as requiring that form.

**This is not a green light to be careless.** Notification access is
separately flagged by Google Play Protect as one of four permissions
"frequently abused for financial fraud" (alongside `RECEIVE_SMS`,
`READ_SMS`, `ACCESSIBILITY`) for apps installed via sideloading — this
shouldn't trigger for users who install through Play normally, but
reinforces that Play's manual/automated review will likely scrutinize
*what the notification listener actually does with the data* under the
general **User Data / Personal and Sensitive Information policy** —
prominent disclosure before access, ability to see what's collected, and
accurate Data Safety answers — rather than the SMS-specific declaration
form. The onboarding flow built this session (ยง2.22) and the existing
data-minimization design (raw text discarded immediately, ยง2.2/ยง3) are
exactly the substance of what that policy area is checking for; there's
no separate form-filling step analogous to the SMS one identified.

**Caveat**: Play policy is enforced partly through automated matching and
partly through discretionary human review, and enforcement has reportedly
tightened over time for exactly this class of permission (financial apps
reading device-wide signals). Budget for the possibility that Play's
review team asks a clarifying question specifically about notification
scope even without a formal declaration form — the onboarding disclosure
and this file's own data-minimization history are the evidence to point to
if that happens. Re-check the current Permissions Declaration Form list in
Play Console directly before submitting, since this was researched, not
assumed, but policy pages do change.

### 10.3 Standard submission checklist (not currently blockers, but not yet done)

- [ ] Play Console developer account registration (one-time $25 fee) if
      not already done, plus identity verification (government ID for
      personal accounts; D-U-N-S number for organization accounts) —
      Google has been rolling out mandatory identity verification for new
      developer accounts.
- [ ] Store listing assets: app icon (512×512 hi-res, plus the real
      adaptive icon already shipped per ยง Decision Log 2026-08-15/16),
      feature graphic (1024×500), at least 2 phone screenshots, short
      description (โ‰ค80 chars), full description (โ‰ค4000 chars).
- [ ] Content rating questionnaire (IARC) — straightforward for a finance
      utility app with no user-generated content, but still required.
- [ ] Target audience & content declaration — this app is not
      child-directed; declare accordingly, and note the app is not itself
      a regulated financial product (it doesn't move money, lend, or give
      financial advice) — worth stating that explicitly in the store
      listing per current guidance that financial-category apps face
      extra scrutiny on any language that could read as investment/credit
      claims.
- [ ] Ads declaration (the app shows ads — Play Console has a direct
      yes/no toggle plus a "contains ads" store-listing badge).
- [ ] Account deletion — Play policy requires apps that support account
      creation to offer in-app account *and data* deletion; this app has
      no account/login concept, but "Delete all data" already exists
      (ยง2.13) — confirm during Data Safety form completion whether this
      needs to be declared as satisfying that requirement or whether it's
      out of scope since there's no account system at all.

### 10.4 Release signing — what actually got wired up this session

`app/build.gradle` previously had a `buildTypes.release` block
(minification/shrinking) but **no `signingConfig` at all** — a
`bundleRelease`/`assembleRelease` build would have produced an unsigned
artifact. This session added:

- A `signingConfigs.release` block that reads from a **local, git-ignored
  `keystore.properties`** file (never the committed `build.gradle` itself)
  — `keystore.properties.example` at the repo root shows the format.
- If `keystore.properties` doesn't exist (fresh clone, CI without secrets
  configured), the release build type simply has no signing config.
  `bundleRelease` will still **succeed** but produce an **unsigned**
  `.aab` — Gradle doesn't hard-fail at build time for this, the failure
  only shows up later when you try to `adb install` it (rejected, no
  signature) or upload it to Play Console (rejected on upload). Don't
  mistake a clean build for a ready-to-upload one without
  `keystore.properties` actually present and correct.
- `.gitignore` updated to exclude `keystore.properties` alongside the
  already-ignored `*.jks`/`*.keystore`.

**Still a manual step, deliberately not automated**: actually generating
the keystore. This can't be done inside this repo/session — it's a secret
only you should generate and hold. One-time, from a terminal with a JDK
available:

```bash
keytool -genkeypair -v -keystore release-upload-key.jks \
  -alias expense-tracker-upload -keyalg RSA -keysize 2048 -validity 10000
```

Answers the prompts interactively (name, org, password — pick a strong
password and **store it somewhere durable**; losing this file or its
password with no backup means losing the ability to update this app on
Play ever again, since Google can't recover it for you). Place the
resulting `.jks` file outside the repo (or anywhere already covered by
`.gitignore`) and fill in `keystore.properties` from the `.example`
template to point at it.

**Play App Signing (recommended, not yet opted into — a Play Console
action, not a code change)**: when you create the app in Play Console and
upload your first release, opt into Play App Signing. Under this model,
the keystore above becomes your **upload key** only — Google holds a
separate **app signing key** and re-signs the distribution APKs it
generates from your uploaded AAB with that key instead. Benefit: if the
upload key is ever lost or compromised, Google can help you rotate to a
new one without losing the app, which isn't possible if you manage the
one-and-only signing key yourself outside this program.

### 10.5 What you actually upload / fill in, concretely

Two different kinds of "submission artifact" — worth being clear on which
is which:

**Files you upload:**
- The **signed `.aab`** (Android App Bundle) — **not** an `.apk`. Google
  has required AAB for all new app submissions since August 2021; a plain
  APK upload isn't accepted for a first submission at all. Build via
  `./gradlew bundleRelease` (parallel to the existing
  `./gradlew assembleDebug` used throughout this project so far) — output
  lands at `app/build/outputs/bundle/release/app-release.aab` once
  release signing (ยง10.4) is in place. This is what actually goes into
  each testing track / production release in Play Console.
- Store listing images: hi-res app icon (512×512 PNG), feature graphic
  (1024×500), at least 2 phone screenshots (per ยง10.3) — uploaded
  directly as image files in the Play Console store listing page, not
  part of the AAB.

**Information you fill in (Play Console web forms, nothing to "upload"
as a file for these):**
- Store listing text: app name, short description (โ‰ค80 chars), full
  description (โ‰ค4000 chars).
- Content rating questionnaire (IARC) answers.
- Target audience & content declaration.
- Ads declaration (yes, this app shows ads).
- Data Safety form answers.
- Privacy Policy **URL** (the policy itself is a hosted web page you
  control, e.g. on GitHub Pages or your own domain — Play Console only
  needs the link, not a file upload).

**Sequencing note**: the closed-testing requirement (ยง10.1) means your
first `.aab` upload realistically goes to an **Internal Testing** or
**Closed Testing** track, not Production directly — Play Console won't
let a new personal-account app reach Production until the 12-tester/
14-day closed test is satisfied. Build and upload early to that track
once you have a signed release build, rather than waiting until
everything else on this checklist is also done — the testing clock only
starts once real testers are opted in and using it.

### 10.7 Target API 36 / AGP 9.1.0 bump (2026-09-04)

Real Play Console feedback (a first Internal Testing upload) confirmed
what ยง10.1 flagged: Internal/Closed Testing tracks are **not** blocked by
the target-API-35 error — only Production publishing is. That upload also
surfaced a separate, more urgent issue (SQLCipher's 16 KB page size
incompatibility — see ยง10.6 once that fix lands) that got prioritized
first. This section is the deferred API 36 work itself.

**Versions chosen, and why** (cross-referenced against official sources
this session, not assumed):

| Component | Before | After | Why this exact version |
|---|---|---|---|
| AGP | 8.5.2 | **9.1.0** | AGP 9.0.0 was the first version to support compileSdk 36 at all; 9.1.0 is the documented stable AGP/Gradle pairing per developer.android.com's own compatibility table |
| Gradle | 8.7 | **9.1.0** | AGP 9.x has a hard requirement on Gradle 9.x — not optional, confirmed in AGP's own release notes |
| compileSdk / targetSdk | 35 | **36** | Exactly what Play's Aug 31, 2026 deadline requires — deliberately not 37 |
| Compose BOM | 2024.02.00 | **2026.04.01** | The last BOM still compileSdk-36-safe. The next one (2026.08.00, Compose 1.12) requires compileSdk **37** and AGP 9.1.1+ — chasing the newest BOM would have silently dragged this project into a higher, not-yet-required SDK target as a side effect |
| androidx.activity / activity-compose | 1.8.2 | **1.13.0** | Needed for correct predictive-back integration under API 36 (see below) |
| androidx.fragment:fragment-ktx | 1.6.2 | **unchanged** | Deliberately left alone — this app only uses `FragmentActivity` for `BiometricPrompt` compatibility, not fragment transactions, so it isn't in the API-36/predictive-back-critical path the way `activity-compose` is. Bump later only if a real build actually demands it. |
| Kotlin | 2.3.20 | **unchanged** | AGP 9.1.0 bundles Kotlin Gradle Plugin 2.2.10 by default, but this project already pins its own newer explicit version (2.3.20) via `buildscript.dependencies`, which should be fine as an override |

**Two Android 16 behavior changes worth knowing about, not just the SDK
number bump**:

1. **Predictive back / `onBackPressed()` removal** — apps targeting API 36
   no longer receive `Activity.onBackPressed()` or `KEYCODE_BACK` at all.
   This app never overrode `onBackPressed()` — it already used
   `androidx.activity.compose.BackHandler` throughout (built on
   `OnBackPressedDispatcher`, the mechanism predictive back actually
   integrates with), so the app's own back-handling code needed no
   changes. Added `android:enableOnBackInvokedCallback="true"` to
   `AndroidManifest.xml`'s `<application>` tag, which is what actually
   opts the app into the system's predictive-back animation/dispatch path.
2. **Edge-to-edge enforcement** — apps targeting Android 15+ can no longer
   opt out of edge-to-edge display; the system draws behind the status/
   navigation bars unconditionally. This app's `Scaffold`-based screens
   generally handle their own insets via Material3's defaults, but this
   has **not been visually verified** — a real device/emulator click-
   through (same as the practice already established after the Play
   Billing/AdMob dependency bump) needs to specifically check that no
   content is obscured behind system bars on every screen, not just that
   the app builds and launches.

**What was NOT verified, and can't be from this environment**: none of
this was compiled. This sandbox has no Android SDK/Gradle network access
— every version number above was cross-checked against multiple official/
authoritative sources (developer.android.com's AGP compatibility table,
the Jetpack Compose release blog, androidx release notes) rather than
recalled from training data, but that is not a substitute for an actual
`./gradlew assembleDebug` run. This is a bigger-than-usual toolchain
change (AGP major version, Gradle major version, Compose BOM two years
newer) — budget real time for a full click-through afterward, the same
way the Kotlin 2.3.20/Room 2.8.4/AGP 8.5.2 bump was handled originally.

**Also needed, not a code change**: the committed `gradle-wrapper.jar`
binary must match the new `distributionUrl`. Per this project's own setup
notes (ยง4), the wrapper jar isn't hand-generated — regenerate it with a
locally installed Gradle โ‰ฅ9.1: `gradle wrapper --gradle-version 9.1.0`,
then commit the updated `gradle/wrapper/gradle-wrapper.jar` alongside this
change. Android Studio can also do this automatically if it detects the
version mismatch when the project is opened.

### 10.8 Account balance visibility toggle (2026-09-04)

Not a Play Store requirement — a privacy improvement requested directly.
The "Account balances" section on `ChartsScreen` (ยง2.11) shows the latest
parsed bank/account balance per source, which is more sensitive than any
single transaction amount (a total-money-available figure, not one
purchase). New `BalanceVisibilityStore` (plain `SharedPreferences`,
matching the existing preference-store pattern) defaults balances to
**hidden** — masked as `₹••••••` — with an eye icon next to the section
header to reveal/hide them, persisted across sessions. Scoped specifically
to this summary section; the separate "Balance after: ₹X" line shown per
transaction in `TransactionDetailDialog` (a historical record tied to one
specific message, not a live "how much money do I have" figure) was left
as-is — a reasonable follow-up if the same masking is wanted there too,
but not assumed to be the same request.

To download the app
python3 -m http.server 8000 --directory app/build/outputs/apk/debug

adb shell pidof -s com.autoexpensetracker
adb logcat --pid=<new_pid>


adb install -r app-debug.apk

To download the app
python3 -m http.server 8000 --directory app/build/outputs/apk/debug

adb shell pidof -s com.autoexpensetracker
adb logcat --pid=<new_pid>


adb install -r app-debug.apk