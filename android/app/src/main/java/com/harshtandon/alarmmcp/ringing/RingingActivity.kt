package com.harshtandon.alarmmcp.ringing

import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.harshtandon.alarmmcp.R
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
      AgentAlarmTheme(dark = true) { RingingScreen(onDismiss = { RingingService.dismiss(this) }) }
    }
    lifecycleScope.launch {
      RingingService.isRinging.first { !it }
      finish()
    }
  }
}

@Composable
private fun RingingScreen(onDismiss: () -> Unit) {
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
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceEvenly,
    ) {
      Text(
        DateFormat.getTimeFormat(context).format(now),
        style = MaterialTheme.typography.displayLarge,
      )
      Text(stringResource(R.string.alarm_ringing), style = MaterialTheme.typography.headlineSmall)
      Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
        Text(stringResource(R.string.dismiss), style = MaterialTheme.typography.titleLarge)
      }
    }
  }
}
