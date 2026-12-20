package com.harshtandon.alarmmcp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.RecentAlarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Lets the person choose the local date, time and label of a new alarm, or change those of [alarm].
 * A new alarm can start from the time and label of [reused], an alarm that is over, on the next
 * date that time comes. It covers the screen so that the clock dial, date, label and Save all fit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditor(
  alarm: Alarm?,
  problem: SaveResult?,
  onAllowExactAlarms: () -> Unit,
  onSave: (Instant, String?) -> Unit,
  onDelete: () -> Unit,
  onCancel: () -> Unit,
  reused: RecentAlarm? = null,
) {
  val clock by rememberPhoneClock()
  val start = remember {
    alarm?.nextRing?.toLocalMinute(clock.zone)
      ?: reused?.scheduledAt?.toLocalMinute(clock.zone)
      ?: clock.now.toLocalMinute(clock.zone).plusHours(1)
  }
  val timeState =
    rememberTimePickerState(
      initialHour = start.hour,
      initialMinute = start.minute,
      is24Hour = clock.is24Hour,
    )
  LaunchedEffect(clock.is24Hour) { timeState.is24hour = clock.is24Hour }
  var typing by rememberSaveable { mutableStateOf(false) }
  var label by rememberSaveable { mutableStateOf((alarm?.label ?: reused?.label).orEmpty()) }
  var currentDate by rememberSaveable { mutableStateOf(start.toLocalDate().takeIf { alarm != null }) }
  var chosenDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
  var choosingDate by rememberSaveable { mutableStateOf(false) }

  val time = LocalTime.of(timeState.hour, timeState.minute)
  val date = chosenDate ?: nextDateFor(time, currentDate, clock)
  // An untouched time keeps its exact instant, even when the clock shows that time twice in a night.
  val ringsAt =
    alarm?.nextRing?.takeIf { it.toLocalMinute(clock.zone) == date.atTime(time) }
      ?: date.atTime(time).atZone(clock.zone).toInstant()
  val inFuture = ringsAt.isAfter(clock.now)
  val trimmedLabel = label.trim()
  val labelFits = trimmedLabel.codePointCount(0, trimmedLabel.length) <= Alarm.MAX_LABEL_LENGTH

  // After a zone change or a snooze, show an untouched alarm's next ring so saving does not move it.
  var shownZone by rememberSaveable { mutableStateOf(clock.zone.id) }
  var shownRing by rememberSaveable { mutableStateOf(alarm?.nextRing) }
  LaunchedEffect(clock.zone, alarm?.nextRing) {
    val nextRing = alarm?.nextRing
    if (shownZone == clock.zone.id && shownRing == nextRing) return@LaunchedEffect
    // The date moves on by itself once the time has passed, so compare what the person chose.
    val untouched =
      (chosenDate ?: currentDate)?.atTime(time) == shownRing?.toLocalMinute(ZoneId.of(shownZone))
    if (nextRing != null && untouched) {
      val local = nextRing.toLocalMinute(clock.zone)
      timeState.hour = local.hour
      timeState.minute = local.minute
      currentDate = local.toLocalDate()
      chosenDate = null
    }
    shownZone = clock.zone.id
    shownRing = nextRing
  }

  val scroll = rememberScrollState()
  // The message is at the top, which may be out of view from the label field.
  LaunchedEffect(problem) { if (problem != null) scroll.animateScrollTo(0) }

  Dialog(
    onDismissRequest = onCancel,
    properties =
      DialogProperties(
        dismissOnClickOutside = false,
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
      ),
  ) {
    ReadableStatusBarIcons()
    Scaffold(
      modifier = Modifier.fillMaxSize().imePadding(),
      topBar = {
        TopAppBar(
          title = {
            Text(stringResource(if (alarm == null) R.string.new_alarm else R.string.edit_alarm))
          },
          actions = {
            if (alarm != null) {
              IconButton(onClick = onDelete) {
                Icon(
                  painterResource(R.drawable.ic_delete),
                  contentDescription = stringResource(R.string.delete_alarm),
                )
              }
            }
          },
        )
      },
      bottomBar = {
        Row(
          modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
          TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
          Button(
            enabled = inFuture && labelFits,
            onClick = { onSave(ringsAt, trimmedLabel.ifEmpty { null }) },
          ) {
            Text(stringResource(R.string.save))
          }
        }
      },
    ) { padding ->
      Column(
        modifier =
          Modifier.fillMaxSize()
            .padding(padding)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (problem == SaveResult.SchedulingUnavailable) {
          Text(stringResource(R.string.scheduling_unavailable), color = MaterialTheme.colorScheme.error)
        }
        if (problem == SaveResult.TooManyAlarms) {
          Text(stringResource(R.string.too_many_alarms), color = MaterialTheme.colorScheme.error)
        }
        if (problem == SaveResult.ExactAlarmAccessRequired) {
          Text(
            stringResource(
              if (alarm == null) R.string.exact_alarm_access_required
              else R.string.edit_needs_exact_alarms
            ),
            color = MaterialTheme.colorScheme.error,
          )
          TextButton(onClick = onAllowExactAlarms) {
            Text(stringResource(R.string.allow_exact_alarms))
          }
        }
        if (typing) TimeInput(state = timeState) else TimePicker(state = timeState)
        // Material 3 1.4.0 has a toggle for this, but it announces the mode already in use.
        IconButton(onClick = { typing = !typing }) {
          Icon(
            painterResource(if (typing) R.drawable.ic_clock else R.drawable.ic_keyboard),
            contentDescription = stringResource(if (typing) R.string.use_dial else R.string.type_time),
          )
        }
        val dateText = dayAndDate(date, clock)
        val chooseDateLabel = stringResource(R.string.choose_date, dateText)
        OutlinedButton(
          onClick = { choosingDate = true },
          modifier = Modifier.fillMaxWidth().semantics { contentDescription = chooseDateLabel },
        ) {
          Text(dateText, textAlign = TextAlign.Center)
        }
        if (!inFuture) {
          Text(stringResource(R.string.time_not_in_future), color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(
          value = label,
          onValueChange = { label = it.replace('\n', ' ') },
          modifier = Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.label_optional)) },
          supportingText =
            if (labelFits) null else ({ Text(stringResource(R.string.label_too_long)) }),
          isError = !labelFits,
          singleLine = true,
        )
      }
    }
  }

  if (choosingDate) {
    val today = clock.now.atZone(clock.zone).toLocalDate()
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
            pickerState.selectedDateMillis?.let { chosenDate = it.toUtcDate() }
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

/** The editor has its own window, which would otherwise show white icons on a light background. */
@Composable
private fun ReadableStatusBarIcons() {
  val view = LocalView.current
  val lightBackground = MaterialTheme.colorScheme.surface.luminance() > 0.5f
  SideEffect {
    val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
    WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = lightBackground
  }
}

/**
 * The alarm's current date while that time is still ahead. Otherwise, as for a new alarm, today
 * when the time is still ahead and tomorrow when it has passed.
 */
private fun nextDateFor(time: LocalTime, currentDate: LocalDate?, clock: PhoneClock): LocalDate {
  val today = clock.now.atZone(clock.zone).toLocalDate()
  return listOfNotNull(currentDate, today).firstOrNull {
    it.atTime(time).atZone(clock.zone).toInstant().isAfter(clock.now)
  } ?: today.plusDays(1)
}

private fun Instant.toLocalMinute(zone: ZoneId): LocalDateTime =
  LocalDateTime.ofInstant(this, zone).truncatedTo(ChronoUnit.MINUTES)

private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
  Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
