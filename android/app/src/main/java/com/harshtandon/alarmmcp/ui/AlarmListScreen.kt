package com.harshtandon.alarmmcp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmListScreen(
  alarms: List<Alarm>,
  onAddAlarm: () -> Unit,
  onEditAlarm: (Alarm) -> Unit,
  onConnectAssistant: (() -> Unit)?,
  saved: Alarm?,
  onSavedShown: () -> Unit,
  banner: @Composable () -> Unit = {},
) {
  val clock by rememberPhoneClock()
  val snackbars = remember { SnackbarHostState() }
  if (saved != null) {
    val text =
      stringResource(R.string.alarm_set, remember(saved) { timeUntil(saved.nextRing, Instant.now()) })
    LaunchedEffect(saved) {
      snackbars.showSnackbar(text)
      onSavedShown()
    }
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.app_name)) },
        actions = {
          if (onConnectAssistant != null) {
            TextButton(onClick = onConnectAssistant) {
              Text(stringResource(R.string.connect_assistant))
            }
          }
        },
      )
    },
    floatingActionButton = {
      FloatingActionButton(onClick = onAddAlarm) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add_alarm))
      }
    },
    snackbarHost = { SnackbarHost(snackbars) },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      banner()
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
      ) {
        if (alarms.isEmpty()) {
          item {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(stringResource(R.string.empty_alarms), style = MaterialTheme.typography.bodyLarge)
              if (onConnectAssistant != null) {
                Text(
                  stringResource(R.string.empty_alarms_assistant),
                  style = MaterialTheme.typography.bodyMedium,
                )
              }
            }
          }
        }
        alarms.firstOrNull { it.nextRing.isAfter(clock.now) }?.let { next ->
          item {
            Text(
              stringResource(R.string.next_alarm, timeUntil(next.nextRing, clock.now)),
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
        items(alarms, key = { it.id }) { alarm ->
          AlarmRow(alarm, clock, onEdit = { onEditAlarm(alarm) })
        }
      }
    }
  }
}

@Composable
private fun AlarmRow(alarm: Alarm, clock: PhoneClock, onEdit: () -> Unit) {
  ListItem(
    modifier = Modifier.clickable(onClickLabel = stringResource(R.string.edit_alarm), onClick = onEdit),
    headlineContent = {
      Text(localTime(alarm.nextRing, clock), style = MaterialTheme.typography.displaySmall)
    },
    supportingContent = {
      Column {
        if (alarm.label != null) Text(alarm.label, style = MaterialTheme.typography.titleMedium)
        Text(dayAndDate(alarm.nextRing.atZone(clock.zone).toLocalDate(), clock))
      }
    },
    trailingContent =
      if (alarm.snoozedUntil != null) ({ Text(stringResource(R.string.snoozed)) }) else null,
  )
}
