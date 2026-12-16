package com.autoexpensetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autoexpensetracker.ui.theme.MutedText
import com.autoexpensetracker.util.OtherSummary
import com.autoexpensetracker.util.formatInrWhole
import androidx.compose.ui.res.stringResource
import com.autoexpensetracker.R

/**
 * Shown when a real share of recent spending is uncategorised. Spending in "Other" tells the
 * user nothing in Charts or Budgets; sorting the few biggest merchants fixes most of it, and
 * each choice is remembered for that merchant from then on.
 */
@Composable
internal fun OtherNudgeCard(summary: OtherSummary, onSort: () -> Unit, onDismiss: () -> Unit) {
    val percent = if (summary.totalSpend > 0.0) (summary.otherSpend / summary.totalSpend * 100.0).toInt() else 0
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 4.dp, bottom = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.sort_your_other_spending),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Hide this card", tint = MutedText)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "${formatInrWhole(summary.otherSpend)} ($percent% of your spending in the last 3 months) isn't in any category yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedText,
                modifier = Modifier.padding(end = 12.dp)
            )
            Text(
                stringResource(R.string.pick_a_category_for_your),
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
                modifier = Modifier.padding(top = 4.dp, end = 12.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onSort) { Text(stringResource(R.string.sort_now)) }
        }
    }
}
