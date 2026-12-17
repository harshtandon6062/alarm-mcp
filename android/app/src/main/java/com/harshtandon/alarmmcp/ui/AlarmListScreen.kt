package com.harshtandon.alarmmcp.ui

import android.text.format.DateFormat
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmListScreen(
  alarms: List<Alarm>,
  onAddAlarm: () -> Unit,
  onConnectAssistant: (() -> Unit)?,
  banner: @Composable () -> Unit = {},
) {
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
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      banner()
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
      ) {
        if (alarms.isEmpty()) {
          item {
            Text(
              stringResource(R.string.empty_alarms),
              modifier = Modifier.padding(16.dp),
              style = MaterialTheme.typography.bodyLarge,
            )
          }
        }
        items(alarms, key = { it.id }) { alarm -> AlarmRow(alarm) }
      }
    }
  }
}

@Composable
private fun AlarmRow(alarm: Alarm) {
  val local = alarm.nextRing.atZone(ZoneId.systemDefault())
  ListItem(
    headlineContent = {
      Text(
        DateFormat.getTimeFormat(LocalContext.current).format(Date.from(alarm.nextRing)),
        style = MaterialTheme.typography.displaySmall,
      )
    },
    overlineContent = alarm.label?.let { label -> { Text(label) } },
    supportingContent = { Text(local.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))) },
    trailingContent =
      if (alarm.snoozedUntil != null) ({ Text(stringResource(R.string.snoozed)) }) else null,
  )
}
