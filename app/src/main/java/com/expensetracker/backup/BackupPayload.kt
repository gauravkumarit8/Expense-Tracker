package com.autoexpensetracker.backup

import com.autoexpensetracker.data.Budget
import com.autoexpensetracker.data.Reminder
import com.autoexpensetracker.data.Transaction
import com.autoexpensetracker.util.ManualBalanceStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Full local backup of user data. The user chooses the save location through the
 * system file picker and may protect the file with a password (see BackupCrypto);
 * without one it is plain JSON.
 */
@Serializable
data class BackupPayload(
    val formatVersion: Int = 1,
    val exportedAtMillis: Long,
    val transactions: List<Transaction>,
    val reminders: List<Reminder>,
    val budgets: List<Budget>,
    // 2026-09-28: manual account balances used to be silently left out of
    // backups. Nullable (null = "this backup predates the field") so that
    // restoring an OLD backup leaves the user's current manual balances
    // alone instead of wiping them, and older app versions simply ignore
    // the extra keys (ignoreUnknownKeys). formatVersion stays 1.
    val manualBalances: List<ManualBalanceStore.Entry>? = null,
    val hiddenBalanceSources: List<String>? = null,
    /** Merchant category rules, one encoded line each (see CategoryRules.encodeLine). Null in older backups. */
    val categoryRules: List<String>? = null
)

object BackupSerializer {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun toJson(payload: BackupPayload): String = json.encodeToString(BackupPayload.serializer(), payload)

    fun fromJson(text: String): BackupPayload = json.decodeFromString(BackupPayload.serializer(), text)
}