package com.harshtandon.alarmmcp.pairing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.delivery.fetchCommands
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    Text(
      "$assistant can also see how alarms it creates ended (deleted, dismissed, missed, skipped " +
        "or cancelled) and when, until seven days after they were due, or until you disconnect " +
        "it. It never sees Recent, the labels or custom details of ended alarms, or how other " +
        "assistants’ alarms ended."
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      TextButton(enabled = !busy, onClick = { onDecision(false) }) { Text("Cancel") }
      Button(enabled = !busy, onClick = { onDecision(true) }) { Text("Allow") }
    }
  }
}

private const val CODE_LIFETIME_MILLIS = 300_000L

/**
 * Pass the configured Worker origin and applicationContext.noBackupFilesDir.
 * [elapsedMillis] must keep counting while the phone sleeps and ignore changes to its clock.
 */
@Composable
fun PairingScreen(
  origin: String,
  noBackupFilesDir: File,
  onDone: () -> Unit,
  elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) {
  val client = remember(origin, noBackupFilesDir) { PairingClient(origin, noBackupFilesDir) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  // Saved because the person leaves for Claude while the code is in use.
  var code by rememberSaveable { mutableStateOf<String?>(null) }
  var expiresAt by rememberSaveable { mutableLongStateOf(0) }
  var secondsLeft by remember { mutableLongStateOf(0) }
  var approval by rememberSaveable { mutableStateOf<Approval?>(null) }
  var message by rememberSaveable { mutableStateOf("") }
  var allowUnconfirmed by rememberSaveable { mutableStateOf(false) }
  var busy by remember(client) { mutableStateOf(false) }
  var approved by rememberSaveable { mutableStateOf(false) }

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
        // Keep both choices for a pending request. Expiry may have cleared it during the call.
        if (allowUnconfirmed) return@launch
        if (approval != null) {
          message = "Couldn’t confirm cancellation. Check your network and try again."
        } else if (message.isEmpty()) {
          code = null
          message = "Couldn’t verify the connection. Check your network and generate a new code."
        }
      } finally {
        busy = false
      }
    }
  }

  if (code != null) {
    LaunchedEffect(expiresAt) {
      while (true) {
        secondsLeft = (expiresAt - elapsedMillis() + 999) / 1000
        if (secondsLeft <= 0) break
        delay(250)
      }
      // The Worker drops the code and any request made with it at the same time.
      code = null
      approval = null
      message = if (allowUnconfirmed) {
        "This code has expired. Claude may already have access. Check the connection in Claude."
      } else {
        "This code has expired. Generate a new one."
      }
    }
  }

  Column(
    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp)
  ) {
    val pending = approval
    when {
      approved -> {
        Text("Claude is approved", style = MaterialTheme.typography.headlineSmall)
        Text("Return to Claude now and select Continue to finish connecting.")
        Text("Then try asking Claude:\n“Set an alarm for 7 AM tomorrow.”")
        Text("If you used Agent Alarm on another phone, alarms saved there may still ring.")
      }
      pending != null -> ApprovalPrompt(pending.assistant, busy) { allow ->
        submit {
          if (allow) allowUnconfirmed = true
          try {
            withContext(Dispatchers.IO) { client.decide(pending, allow) }
          } finally {
            // Allow may have reached the Worker even when its reply was lost.
            if (allow) fetchCommands(context, register = true)
          }
          approval = null
          code = null
          approved = allow
          allowUnconfirmed = false
          message = if (allow) "" else "Connection cancelled."
        }
      }
      else -> {
        Text("Connect Claude", style = MaterialTheme.typography.headlineSmall)
        Text("1. In Claude’s connector settings, add a custom connector with this URL.")
        SelectionContainer { Text("$origin/mcp") }
        OutlinedButton(onClick = { context.copy("Connector URL", "$origin/mcp") }) {
          Text("Copy URL")
        }
        Text("2. Generate a code here and enter it on the Agent Alarm page that Claude opens.")
        code?.let { digits ->
          SelectionContainer { Text(digits, style = MaterialTheme.typography.displaySmall) }
          Text("Expires in %d:%02d".format(secondsLeft / 60, secondsLeft % 60))
          OutlinedButton(onClick = { context.copy("Pairing code", digits) }) { Text("Copy code") }
          Text("3. Come back and check for Claude’s request. Nothing is shared until you allow it.")
          Button(enabled = !busy, onClick = {
            submit {
              val request = withContext(Dispatchers.IO) { client.pending() }
              if (code == null) return@submit
              approval = request
              if (approval == null) message = "No request yet. Enter the code in Claude, then check again."
            }
          }) { Text("Check for request") }
        }
        Button(enabled = !busy, onClick = {
          code = null
          allowUnconfirmed = false
          submit {
            // Counting from before the request never shows a code that has already expired.
            val requestedAt = elapsedMillis()
            val digits = withContext(Dispatchers.IO) { client.start() }
            expiresAt = requestedAt + CODE_LIFETIME_MILLIS
            secondsLeft = CODE_LIFETIME_MILLIS / 1000
            code = digits
          }
        }) { Text(if (code == null) "Generate code" else "Generate new code") }
        if (code != null) Text("A new code replaces this one.")
      }
    }
    if (allowUnconfirmed && approval != null && !busy) {
      Text(
        "Couldn’t confirm your choice. Claude may already have access. " +
          "Try Allow again, or Cancel if the request is still pending."
      )
    } else if (message.isNotEmpty()) Text(message)
    if (busy) Text("Contacting Agent Alarm…")
    TextButton(enabled = !busy, onClick = onDone) { Text(if (approved) "Done" else "Back") }
  }
}

private fun Context.copy(label: String, text: String) {
  getSystemService(ClipboardManager::class.java)
    .setPrimaryClip(ClipData.newPlainText(label, text))
  // Newer versions confirm the copy themselves.
  if (Build.VERSION.SDK_INT < 33) {
    Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
  }
}
