@file:OptIn(ExperimentalMaterial3Api::class)

package com.autoexpensetracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autoexpensetracker.ui.theme.MutedText
import com.autoexpensetracker.util.HomeCards
import com.autoexpensetracker.util.SalaryOverride
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource
import com.autoexpensetracker.R

/**
 * Lets the user say what they were paid and on which day, for the "Since your salary" card.
 * Automatic detection needs a couple of months of history and can pick the wrong credit; this
 * covers both. "Use automatic detection instead" removes the entry again.
 */
@Composable
internal fun SalaryEditDialog(
    initialAmount: Double?,
    initialDateMillis: Long,
    hasCustom: Boolean,
    onSave: (SalaryOverride) -> Unit,
    onUseAutomatic: () -> Unit,
    onDismiss: () -> Unit
) {
    val now = remember { System.currentTimeMillis() }
    var amountText by remember {
        mutableStateOf(
            if (initialAmount == null) "" else if (initialAmount == Math.floor(initialAmount)) initialAmount.toLong().toString() else initialAmount.toString()
        )
    }
    var dateMillis by remember { mutableStateOf(initialDateMillis) }
    var showPicker by remember { mutableStateOf(false) }
    val amount = HomeCards.parseSalaryAmount(amountText)
    val dateOk = HomeCards.isAcceptableDate(dateMillis, now)
    val dateFormat = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.your_salary)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.say_what_you_were_paid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedText
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(stringResource(R.string.amount_rs)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = amountText.isNotBlank() && amount == null,
                    supportingText = { if (amountText.isNotBlank() && amount == null) Text(stringResource(R.string.enter_an_amount_such_as)) }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = { showPicker = true }) { Text("Paid on: ${dateFormat.format(Date(dateMillis))}") }
                if (!dateOk) {
                    Text(
                        stringResource(R.string.choose_a_date_that_is),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (hasCustom) {
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = onUseAutomatic) { Text(stringResource(R.string.use_automatic_detection_instead)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (amount != null && dateOk) onSave(SalaryOverride(amount, dateMillis)) },
                enabled = amount != null && dateOk
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )

    if (showPicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = HomeCards.localToPickerUtc(dateMillis))
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { dateMillis = HomeCards.pickerUtcToLocalNoon(it) }
                    showPicker = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.cancel)) } }
        ) { DatePicker(state = pickerState) }
    }
}
