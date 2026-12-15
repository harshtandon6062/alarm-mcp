package com.harshtandon.alarmmcp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
        AlarmListScreen(alarms = current, onAddAlarm = { editing = true })
        if (editing) {
          AlarmEditor(
            problem = null,
            onSave = { at -> if (alarms.save(at) is SaveResult.Saved) editing = false },
            onCancel = { editing = false },
          )
        }
      }
    }
  }
}
