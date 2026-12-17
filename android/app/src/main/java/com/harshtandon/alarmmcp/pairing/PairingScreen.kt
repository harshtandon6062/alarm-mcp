package com.harshtandon.alarmmcp.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import com.harshtandon.alarmmcp.delivery.fetchCommands
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ApprovalPrompt(assistant: String, busy: Boolean, onDecision: (Boolean) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("Allow $assistant to manage alarms?", style = MaterialTheme.typography.titleLarge)
    Text(
      "$assistant can view and manage all current alarms, including alarms you created " +
        "manually and metadata from other assistants."
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      TextButton(enabled = !busy, onClick = { onDecision(false) }) { Text("Cancel") }
      Button(enabled = !busy, onClick = { onDecision(true) }) { Text("Allow") }
    }
  }
}

/** Pass the configured Worker origin and applicationContext.noBackupFilesDir. */
@Composable
fun PairingScreen(origin: String, noBackupFilesDir: File, onDone: () -> Unit) {
  val client = remember(origin, noBackupFilesDir) { PairingClient(origin, noBackupFilesDir) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var code by remember(client) { mutableStateOf<String?>(null) }
  var approval by remember(client) { mutableStateOf<Approval?>(null) }
  var message by remember(client) { mutableStateOf("") }
  var busy by remember(client) { mutableStateOf(false) }
  var approved by remember(client) { mutableStateOf(false) }

  fun submit(action: suspend () -> Unit) {
    if (busy) return
    busy = true
    message = ""
    scope.launch {
      try {
        action()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        approval = null
        code = null
        message = "Couldn’t verify the connection. Check your network and generate a new code."
      } finally {
        busy = false
      }
    }
  }

  Column(
    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp)
  ) {
    val pending = approval
    when {
      approved -> Text("Approved. Return to Claude and select Continue to finish connecting.")
      pending != null -> ApprovalPrompt(pending.assistant, busy) { allow ->
        submit {
          try {
            withContext(Dispatchers.IO) { client.decide(pending, allow) }
          } finally {
            // Allow may have reached the Worker even when its reply was lost.
            if (allow) fetchCommands(context, register = true)
          }
          approval = null
          code = null
          approved = allow
          if (!allow) message = "Connection cancelled."
        }
      }
      else -> {
        Text("Connect Claude", style = MaterialTheme.typography.headlineSmall)
        Text("In Claude, add a custom connector with this URL. Generate a code here and enter it on the Agent Alarm page.")
        SelectionContainer { Text("$origin/mcp") }
        code?.let { digits ->
          SelectionContainer { Text(digits, style = MaterialTheme.typography.displaySmall) }
          Text("Valid for five minutes. After entering the code, check for Claude’s request here.")
          Button(enabled = !busy, onClick = {
            submit {
              approval = withContext(Dispatchers.IO) { client.pending() }
              if (approval == null) message = "No request yet. Enter the code in Claude, then check again."
            }
          }) { Text("Check for request") }
        }
        Button(enabled = !busy, onClick = {
          submit { code = withContext(Dispatchers.IO) { client.start() } }
        }) { Text(if (code == null) "Generate code" else "Generate new code") }
      }
    }
    if (message.isNotEmpty()) Text(message)
    if (busy) Text("Contacting Agent Alarm…")
    TextButton(enabled = !busy, onClick = onDone) { Text(if (approved) "Done" else "Back") }
  }
}
