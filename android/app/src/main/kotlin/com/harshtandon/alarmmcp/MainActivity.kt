package com.harshtandon.alarmmcp

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ui.AlarmEditor
import com.harshtandon.alarmmcp.ui.AlarmListScreen
import com.harshtandon.alarmmcp.ui.theme.AgentAlarmTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val alarms = (application as AgentAlarmApplication).alarms
    setContent {
      AgentAlarmTheme {
        val current by alarms.current.collectAsStateWithLifecycle()
        var editing by rememberSaveable { mutableStateOf(false) }
        var needsExactAlarmAccess by rememberSaveable { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
          if (alarms.canScheduleExactAlarms()) needsExactAlarmAccess = false
          onPauseOrDispose {}
        }
        AlarmListScreen(alarms = current, onAddAlarm = { editing = true })
        if (editing) {
          AlarmEditor(
            needsExactAlarmAccess = needsExactAlarmAccess,
            onAllowExactAlarms = ::openExactAlarmSettings,
            onSave = { at ->
              when (alarms.save(at)) {
                is SaveResult.Saved -> editing = false
                SaveResult.ExactAlarmAccessRequired -> needsExactAlarmAccess = true
              }
            },
            onCancel = {
              editing = false
              needsExactAlarmAccess = false
            },
          )
        }
      }
    }
  }

  private fun openExactAlarmSettings() {
    // Android only reports missing access on versions that have this settings page.
    if (Build.VERSION.SDK_INT < 31) return
    startActivity(
      Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri())
    )
  }
}
