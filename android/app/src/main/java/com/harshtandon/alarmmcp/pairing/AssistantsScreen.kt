package com.harshtandon.alarmmcp.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.delivery.sendRevocations
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connected assistants, each of which can be disconnected on its own. */
@Composable
fun AssistantsScreen(
  origin: String,
  noBackupFilesDir: File,
  onConnect: () -> Unit,
  onDone: () -> Unit,
) {
  val client = remember(origin, noBackupFilesDir) { PairingClient(origin, noBackupFilesDir) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var assistants by remember { mutableStateOf<List<Assistant>?>(null) }
  var busy by remember { mutableStateOf(false) }
  var message by rememberSaveable { mutableStateOf("") }
  var reload by remember { mutableIntStateOf(0) }
  LaunchedEffect(client, reload) {
    assistants = withContext(Dispatchers.IO) { client.assistants() }
    // Then ask which approvals finished in the browser and drop any that never can (#110).
    assistants = withContext(Dispatchers.IO) {
      runCatching { client.checkApprovals() }
      client.assistants()
    }
  }
  AssistantsList(
    assistants = assistants ?: return,
    busy = busy,
    onDisconnect = { assistant ->
      busy = true
      message = ""
      scope.launch {
        try {
          val confirmed =
            withContext(Dispatchers.IO) {
              client.disconnect(assistant.grant).also {
                // Blocked here now, so the outcomes of its alarms go too (#29).
                (context.applicationContext as AgentAlarmApplication).alarms
                  .forgetOutcomesOf(assistant.grant)
              }
            }
          // It is blocked here already. Tell the Worker as soon as the phone is online.
          if (!confirmed) sendRevocations(context)
        } catch (_: IOException) {
          message = "Couldn’t disconnect ${assistant.name}. Try again."
        } finally {
          busy = false
          reload++
        }
      }
    },
    onConnect = onConnect,
    onBack = onDone,
    message = message,
  )
}

@Composable
internal fun AssistantsList(
  assistants: List<Assistant>,
  busy: Boolean,
  onDisconnect: (Assistant) -> Unit,
  onConnect: () -> Unit,
  onBack: () -> Unit,
  message: String = "",
) {
  var confirming by remember { mutableStateOf<Assistant?>(null) }
  val dates = remember {
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
  }
  val times = remember {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
      .withZone(ZoneId.systemDefault())
  }
  Column(
    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Text("Assistants", style = MaterialTheme.typography.headlineSmall)
    if (assistants.isEmpty()) Text("No assistants are connected.")
    for (assistant in assistants) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(assistant.name, style = MaterialTheme.typography.titleMedium)
          if (assistant.finishing) {
            // Allowed here, but the browser step hasn't finished, so it has no access yet (#110).
            Text("Finish connecting in ${assistant.name}", style = MaterialTheme.typography.labelLarge)
            Text(
              "Return to ${assistant.name} and select Continue. If the code expires first, " +
                "connect again with a new code."
            )
          } else {
            Text("Connected ${dates.format(assistant.connectedAt)}")
            // Only requests that reached this phone count. The phone can't see what was read.
            Text(assistant.lastActivity?.let { "Last request ${times.format(it)}" } ?: "No requests yet")
          }
          if (assistant.disconnectPending) {
            Text("Disconnect pending", style = MaterialTheme.typography.labelLarge)
            Text(
              "${assistant.name} can’t change alarms on this phone, but the server may still " +
                "allow access until this phone is back online."
            )
          }
        }
        if (!assistant.disconnectPending) {
          OutlinedButton(enabled = !busy, onClick = { confirming = assistant }) {
            Text("Disconnect")
          }
        }
      }
    }
    if (message.isNotEmpty()) Text(message)
    if (busy) Text("Contacting Agent Alarm…")
    Button(enabled = !busy, onClick = onConnect) {
      Text(if (assistants.isEmpty()) "Connect assistant" else "Connect another assistant")
    }
    TextButton(enabled = !busy, onClick = onBack) { Text("Back") }
  }
  confirming?.let { assistant ->
    AlertDialog(
      onDismissRequest = { confirming = null },
      title = { Text("Disconnect ${assistant.name}?") },
      text = {
        Text(
          "${assistant.name} will no longer view or change your alarms. Requests it sent that " +
            "haven’t reached this phone are discarded. Alarms already on this phone stay, " +
            "including ones ${assistant.name} set. Other assistants stay connected. A change " +
            "${assistant.name} asked for may already have taken effect. To use " +
            "${assistant.name} again, connect it with a new code."
        )
      },
      confirmButton = {
        TextButton(onClick = {
          confirming = null
          onDisconnect(assistant)
        }) { Text("Disconnect") }
      },
      dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } },
    )
  }
}
