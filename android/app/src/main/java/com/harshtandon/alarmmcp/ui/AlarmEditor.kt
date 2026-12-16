package com.harshtandon.alarmmcp.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.SaveResult
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Lets the person choose a local date and time for a new alarm. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditor(
  problem: SaveResult?,
  onAllowExactAlarms: () -> Unit,
  onSave: (Instant) -> Unit,
  onCancel: () -> Unit,
) {
  val context = LocalContext.current
  val zone = ZoneId.systemDefault()
  val start = remember { LocalDateTime.now(zone).plusHours(1) }
  val timeState =
    rememberTimePickerState(
      initialHour = start.hour,
      initialMinute = start.minute,
      is24Hour = DateFormat.is24HourFormat(context),
    )
  var date by rememberSaveable { mutableStateOf(start.toLocalDate()) }
  var choosingDate by rememberSaveable { mutableStateOf(false) }
  val dateText = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
  val chooseDateLabel = stringResource(R.string.choose_date, dateText)

  AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.new_alarm)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TimeInput(state = timeState)
        OutlinedButton(
          onClick = { choosingDate = true },
          modifier = Modifier.fillMaxWidth().semantics { contentDescription = chooseDateLabel },
        ) {
          Text(dateText)
        }
        if (problem == SaveResult.NotInFuture) {
          Text(stringResource(R.string.time_not_in_future), color = MaterialTheme.colorScheme.error)
        }
        if (problem == SaveResult.SchedulingUnavailable) {
          Text(stringResource(R.string.scheduling_unavailable), color = MaterialTheme.colorScheme.error)
        }
        if (problem == SaveResult.ExactAlarmAccessRequired) {
          Text(
            stringResource(R.string.exact_alarm_access_required),
            color = MaterialTheme.colorScheme.error,
          )
          TextButton(onClick = onAllowExactAlarms) {
            Text(stringResource(R.string.allow_exact_alarms))
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          val time = LocalTime.of(timeState.hour, timeState.minute)
          onSave(date.atTime(time).atZone(zone).toInstant())
        }
      ) {
        Text(stringResource(R.string.save))
      }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
  )

  if (choosingDate) {
    val today = LocalDate.now(zone)
    val pickerState =
      rememberDatePickerState(
        initialSelectedDateMillis = date.toUtcMillis(),
        selectableDates =
          object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
              !utcTimeMillis.toUtcDate().isBefore(today)

            override fun isSelectableYear(year: Int) = year >= today.year
          },
      )
    DatePickerDialog(
      onDismissRequest = { choosingDate = false },
      confirmButton = {
        TextButton(
          onClick = {
            pickerState.selectedDateMillis?.let { date = it.toUtcDate() }
            choosingDate = false
          }
        ) {
          Text(stringResource(android.R.string.ok))
        }
      },
      dismissButton = {
        TextButton(onClick = { choosingDate = false }) { Text(stringResource(R.string.cancel)) }
      },
    ) {
      DatePicker(state = pickerState, modifier = Modifier.padding(top = 8.dp))
    }
  }
}

private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
  Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
