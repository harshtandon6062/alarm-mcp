package com.harshtandon.alarmmcp.ringing

import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.ui.theme.AgentAlarmTheme
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The dark screen shown over the lock screen while an alarm rings. */
class RingingActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
      )
    }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent {
      AgentAlarmTheme(dark = true) {
        val ringing by RingingService.ringing.collectAsStateWithLifecycle()
        // Keep the last alarms on screen while it closes.
        var shown by remember { mutableStateOf(ringing) }
        if (ringing.isNotEmpty()) shown = ringing
        RingingScreen(
          shown,
          onSnooze = { RingingService.snooze(this) },
          onDismiss = { RingingService.dismiss(this) },
        )
      }
    }
    lifecycleScope.launch {
      RingingService.ringing.first { it.isEmpty() }
      finish()
    }
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (!isVolumeButton(keyCode)) return super.onKeyDown(keyCode, event)
    if (event.repeatCount == 0) RingingService.snooze(this)
    return true
  }

  override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
    isVolumeButton(keyCode) || super.onKeyUp(keyCode, event)

  private fun isVolumeButton(keyCode: Int) =
    keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
}

@Composable
private fun RingingScreen(alarms: List<Alarm>, onSnooze: () -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val now by
    produceState(Date()) {
      while (true) {
        value = Date()
        delay(1_000)
      }
    }
  Surface(modifier = Modifier.fillMaxSize()) {
    Column(
      modifier = Modifier.safeDrawingPadding().padding(32.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Scrolls so that many labels or large text never push the buttons off the screen.
      Column(
        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
      ) {
        Text(
          DateFormat.getTimeFormat(context).format(now),
          style = MaterialTheme.typography.displayLarge,
          textAlign = TextAlign.Center,
        )
        Text(
          ringingTitle(LocalResources.current, alarms.size),
          style = MaterialTheme.typography.titleLarge,
        )
        alarms.mapNotNull { it.label }.forEach {
          Text(it, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        }
      }
      Button(onClick = onSnooze, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
        Text(
          stringResource(if (alarms.size > 1) R.string.snooze_all else R.string.snooze),
          style = MaterialTheme.typography.titleLarge,
        )
      }
      OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
        Text(
          stringResource(if (alarms.size > 1) R.string.dismiss_all else R.string.dismiss),
          style = MaterialTheme.typography.titleLarge,
        )
      }
    }
  }
}

internal fun ringingTitle(resources: Resources, count: Int): String =
  if (count > 1) resources.getQuantityString(R.plurals.alarms_ringing, count, count)
  else resources.getString(R.string.alarm_ringing)
