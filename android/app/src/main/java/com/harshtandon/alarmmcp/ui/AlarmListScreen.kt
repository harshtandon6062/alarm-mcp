package com.harshtandon.alarmmcp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Outcome
import com.harshtandon.alarmmcp.alarm.RecentAlarm

/** A brief message at the bottom of the list. [onEnd] says whether the person chose [action]. */
class Notice(val text: String, val action: String? = null, val onEnd: (Boolean) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmListScreen(
  alarms: List<Alarm>,
  alarmsCanRing: Boolean,
  onAddAlarm: () -> Unit,
  onEditAlarm: (Alarm) -> Unit,
  onToggleAlarm: (Alarm, Boolean) -> Unit,
  onDeleteAlarm: (Alarm) -> Unit,
  onConnectAssistant: (() -> Unit)?,
  notice: Notice?,
  /** Connect assistant leaves the top bar once any assistant is connected or being disconnected. */
  assistantsConnected: Boolean = false,
  onOpenSettings: () -> Unit = {},
  banner: @Composable () -> Unit = {},
  recent: List<RecentAlarm> = emptyList(),
  onReuseAlarm: (RecentAlarm) -> Unit = {},
) {
  val clock by rememberPhoneClock()
  val snackbars = remember { SnackbarHostState() }
  LaunchedEffect(notice) {
    if (notice == null) return@LaunchedEffect
    val result =
      snackbars.showSnackbar(
        notice.text,
        notice.action,
        duration = if (notice.action == null) SnackbarDuration.Short else SnackbarDuration.Long,
      )
    notice.onEnd(result == SnackbarResult.ActionPerformed)
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.app_name)) },
        actions = {
          if (onConnectAssistant != null && !assistantsConnected) {
            TextButton(onClick = onConnectAssistant) {
              Text(stringResource(R.string.connect_assistant))
            }
          }
          IconButton(onClick = onOpenSettings) {
            Icon(
              painterResource(R.drawable.ic_settings),
              contentDescription = stringResource(R.string.settings),
            )
          }
        },
      )
    },
    floatingActionButton = {
      FloatingActionButton(onClick = onAddAlarm) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add_alarm))
      }
    },
    snackbarHost = {
      // A long action needs its own line, above all in large text.
      SnackbarHost(snackbars) {
        Snackbar(it, actionOnNewLine = (it.visuals.actionLabel?.length ?: 0) > SHORT_ACTION)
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
        val next = alarms.firstOrNull { it.enabled && it.nextRing.isAfter(clock.now) }
        if (next != null && alarmsCanRing) {
          item {
            Text(
              stringResource(R.string.next_alarm, timeUntil(next.nextRing, clock.now)),
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
        items(alarms, key = { it.id }) { alarm ->
          AlarmRow(
            alarm,
            clock,
            onEdit = { onEditAlarm(alarm) },
            onToggle = { onToggleAlarm(alarm, it) },
            onDelete = { onDeleteAlarm(alarm) },
          )
        }
        recentSection(recent, clock, onReuseAlarm)
      }
    }
  }
}

@Composable
private fun AlarmRow(
  alarm: Alarm,
  clock: PhoneClock,
  onEdit: () -> Unit,
  onToggle: (Boolean) -> Unit,
  onDelete: () -> Unit,
) {
  // The list remembers a row that was swiped away. Undo raises the revision, so the row starts over.
  val swipe = key(alarm.revision) { rememberSwipeToDismissBoxState() }
  SwipeToDismissBox(
    state = swipe,
    onDismiss = { onDelete() },
    backgroundContent = { DeleteBackground(swipe.dismissDirection) },
  ) {
    val time = localTime(alarm.nextRing, clock)
    val day = dayAndDate(alarm.nextRing.atZone(clock.zone).toLocalDate(), clock)
    val deleteLabel = stringResource(R.string.delete_alarm)
    ListItem(
      modifier =
        Modifier.clickable(onClickLabel = stringResource(R.string.edit_alarm), onClick = onEdit)
          .semantics {
            // For people who cannot swipe, as is Delete in the editor.
            customActions =
              listOf(
                CustomAccessibilityAction(deleteLabel) {
                  onDelete()
                  true
                }
              )
          },
      headlineContent = { Text(time, style = MaterialTheme.typography.displaySmall) },
      supportingContent = {
        Column {
          if (alarm.label != null) Text(alarm.label, style = MaterialTheme.typography.titleMedium)
          Text(day)
          if (alarm.enabled && alarm.snoozedUntil != null) {
            Text(stringResource(R.string.snoozed), color = MaterialTheme.colorScheme.primary)
          }
        }
      },
      trailingContent = {
        val name = listOfNotNull(time, day, alarm.label).joinToString()
        Switch(
          checked = alarm.enabled,
          onCheckedChange = onToggle,
          modifier = Modifier.semantics { contentDescription = name },
          enabled = alarm.nextRing.isAfter(clock.now),
        )
      },
      colors = if (alarm.enabled) ListItemDefaults.colors() else subduedColors(),
    )
  }
}

/** Alarms that ended in the last week, collapsed until the person opens them. */
private fun LazyListScope.recentSection(
  recent: List<RecentAlarm>,
  clock: PhoneClock,
  onReuse: (RecentAlarm) -> Unit,
) {
  if (recent.isEmpty()) return
  item(key = "recent") {
    var open by rememberSaveable { mutableStateOf(false) }
    // One item, so that opening or closing the section moves the list once.
    RecentHeader(open) { open = !open }
    if (open) {
      Column {
        recent.forEach { RecentRow(it, clock, onReuse = { onReuse(it) }) }
      }
    }
  }
}

@Composable
private fun RecentHeader(open: Boolean, onToggle: () -> Unit) {
  ListItem(
    modifier =
      Modifier.clickable(
          onClickLabel = stringResource(if (open) R.string.hide_recent else R.string.show_recent),
          onClick = onToggle,
        )
        .semantics { heading() },
    headlineContent = {
      Text(stringResource(R.string.recent), style = MaterialTheme.typography.titleMedium)
    },
    trailingContent = {
      Icon(
        painterResource(R.drawable.ic_expand_more),
        contentDescription = null,
        modifier = Modifier.rotate(if (open) 180f else 0f),
      )
    },
  )
}

@Composable
private fun RecentRow(alarm: RecentAlarm, clock: PhoneClock, onReuse: () -> Unit) {
  val time = localTime(alarm.scheduledAt, clock)
  val day = dayAndDate(alarm.scheduledAt.atZone(clock.zone).toLocalDate(), clock)
  val reuseName = listOfNotNull(alarm.label, time).joinToString()
  val reuseDescription = stringResource(R.string.reuse_alarm, reuseName)
  ListItem(
    modifier = Modifier.semantics(mergeDescendants = true) {},
    headlineContent = { Text(time, style = MaterialTheme.typography.titleLarge) },
    supportingContent = {
      Column {
        if (alarm.label != null) Text(alarm.label, style = MaterialTheme.typography.titleMedium)
        Text(day)
        Text(stringResource(alarm.outcome.text()), color = alarm.outcome.color())
      }
    },
    trailingContent = {
      TextButton(
        onClick = onReuse,
        modifier = Modifier.semantics { contentDescription = reuseDescription },
      ) {
        Text(stringResource(R.string.reuse))
      }
    },
    colors = subduedColors(),
  )
}

private fun Outcome.text() =
  when (this) {
    Outcome.Completed -> R.string.outcome_completed
    Outcome.Missed -> R.string.outcome_missed
    Outcome.Skipped -> R.string.outcome_skipped
  }

/** A missed alarm stands out, because the person may not know that it rang. */
@Composable
private fun Outcome.color() =
  if (this == Outcome.Missed) MaterialTheme.colorScheme.error
  else MaterialTheme.colorScheme.onSurfaceVariant

/** Plainly quieter than an alarm that will ring, and still easy to read. */
@Composable
private fun subduedColors() =
  MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f).let {
    ListItemDefaults.colors(headlineColor = it, supportingColor = it)
  }

@Composable
private fun DeleteBackground(direction: SwipeToDismissBoxValue) {
  if (direction == SwipeToDismissBoxValue.Settled) return
  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(MaterialTheme.colorScheme.errorContainer)
        .padding(horizontal = 24.dp),
    contentAlignment =
      if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart
      else Alignment.CenterEnd,
  ) {
    Icon(
      painterResource(R.drawable.ic_delete),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onErrorContainer,
    )
  }
}

private const val SHORT_ACTION = 8
