@file:OptIn(ExperimentalLayoutApi::class)

package com.autoexpensetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autoexpensetracker.data.Category
import com.autoexpensetracker.data.Transaction
import com.autoexpensetracker.data.TransactionDao
import com.autoexpensetracker.ui.theme.MutedText
import com.autoexpensetracker.util.CategoryRuleActions
import com.autoexpensetracker.util.OtherMerchant
import com.autoexpensetracker.util.OtherSpend
import com.autoexpensetracker.util.formatInrWhole
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.autoexpensetracker.R

/**
 * The biggest merchants whose payments are in "Other", each with one tap per category. A choice
 * moves every payment from that merchant and is remembered for future ones (the same rule the
 * edit dialog's "Always use ...?" creates, and it is listed and removable in Settings).
 * The list refreshes by itself as merchants are sorted.
 */
@Composable
internal fun SortOtherDialog(
    allTransactions: List<Transaction>,
    transactionDao: TransactionDao,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = remember { System.currentTimeMillis() }
    val merchants = remember(allTransactions) { OtherSpend.topMerchants(allTransactions, now, 8) }
    var working by remember { mutableStateOf(false) }

    fun sort(m: OtherMerchant, category: Category) {
        val representative = allTransactions.firstOrNull { it.id == m.representativeId } ?: return
        working = true
        scope.launch {
            try {
                val edited = representative.copy(category = category.name)
                transactionDao.update(edited)
                CategoryRuleActions.applyToMerchant(context, transactionDao, representative, edited)
            } finally {
                working = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sort_your_other_spending_2)) },
        text = {
            if (merchants.isEmpty()) {
                Text(stringResource(R.string.nothing_left_to_sort_here))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(merchants, key = { it.key }) { m ->
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            Text(m.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                "${formatInrWhole(m.total)} in ${m.count} payment${if (m.count == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedText
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                for (category in Category.entries) {
                                    if (category == Category.OTHER) continue
                                    SuggestionChip(
                                        onClick = { sort(m, category) },
                                        enabled = !working,
                                        label = { Text("${category.emoji} ${category.label}") }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } }
    )
}
