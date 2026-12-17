package com.harshtandon.alarmmcp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.delivery.fetchCommands
import com.harshtandon.alarmmcp.pairing.PairingScreen
import com.harshtandon.alarmmcp.ringing.RingingActivity
import com.harshtandon.alarmmcp.ringing.RingingService
import com.harshtandon.alarmmcp.ui.AlarmEditor
import com.harshtandon.alarmmcp.ui.AlarmListScreen
import com.harshtandon.alarmmcp.ui.theme.AgentAlarmTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  // Alarms still ring when this is declined, so the answer needs no handling.
  private val notificationRequest = registerForActivityResult(RequestPermission()) {}

  override fun onCreate(savedInstanceState: Bundle?) {
    // Keeps the status bar icons readable in light and dark appearance.
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    val alarms = (application as AgentAlarmApplication).alarms
    showRingingScreenWhileAlarmRings()
    setContent {
      AgentAlarmTheme {
        val current by alarms.current.collectAsStateWithLifecycle()
        var editing by rememberSaveable { mutableStateOf(false) }
        var editingId by rememberSaveable { mutableStateOf<String?>(null) }
        var saved by remember { mutableStateOf<Alarm?>(null) }
        var problem by remember { mutableStateOf<SaveResult?>(null) }
        LifecycleResumeEffect(Unit) {
          fetchCommands(this@MainActivity, register = true)
          if (problem == SaveResult.ExactAlarmAccessRequired && alarms.canScheduleExactAlarms()) {
            problem = null
          }
          onPauseOrDispose {}
        }
        var pairing by rememberSaveable { mutableStateOf(false) }
        if (pairing) {
          BackHandler { pairing = false }
          Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.safeDrawingPadding()) {
              PairingScreen(BuildConfig.WORKER_ORIGIN, applicationContext.noBackupFilesDir) {
                pairing = false
              }
            }
          }
          return@AgentAlarmTheme
        }
        AlarmListScreen(
          alarms = current,
          onAddAlarm = {
            editingId = null
            editing = true
          },
          onEditAlarm = {
            editingId = it.id
            editing = true
          },
          onConnectAssistant = { pairing = true }.takeIf { BuildConfig.WORKER_ORIGIN.isNotEmpty() },
          saved = saved,
          onSavedShown = { saved = null },
        )
        if (editing) {
          AlarmEditor(
            alarm = current.firstOrNull { it.id == editingId },
            problem = problem,
            onAllowExactAlarms = ::openExactAlarmSettings,
            onSave = { at, label ->
              val result =
                editingId?.let { alarms.edit(it, at, label) } ?: alarms.save(at, label)
              if (result is SaveResult.Saved) {
                saved = result.alarm
                editing = false
                problem = null
                requestNotificationsOnce()
              } else {
                problem = result
              }
            },
            onCancel = {
              editing = false
              problem = null
            },
          )
        }
      }
    }
  }

  /** The notification that opens the ringing screen may be blocked, so the app opens it too. */
  private fun showRingingScreenWhileAlarmRings() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        RingingService.ringing.first { it.isNotEmpty() }
        startActivity(Intent(this@MainActivity, RingingActivity::class.java))
      }
    }
  }

  /** Android needs notifications to show the ringing screen over the lock screen. */
  private fun requestNotificationsOnce() {
    if (Build.VERSION.SDK_INT < 33) return
    val permission = Manifest.permission.POST_NOTIFICATIONS
    val granted = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val declinedBefore = shouldShowRequestPermissionRationale(permission)
    if (!granted && !declinedBefore) notificationRequest.launch(permission)
  }

  private fun openExactAlarmSettings() {
    // Android only reports missing access on versions that have this settings page.
    if (Build.VERSION.SDK_INT < 31) return
    startActivity(
      Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri())
    )
  }
}
