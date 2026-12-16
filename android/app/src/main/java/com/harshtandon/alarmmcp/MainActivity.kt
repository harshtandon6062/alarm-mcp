package com.harshtandon.alarmmcp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.harshtandon.alarmmcp.access.AccessGuide
import com.harshtandon.alarmmcp.access.BlockedBanner
import com.harshtandon.alarmmcp.access.openExactAlarmSettings
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.pairing.AssistantApproval
import com.harshtandon.alarmmcp.pairing.PairingScreen
import com.harshtandon.alarmmcp.ringing.RingingActivity
import com.harshtandon.alarmmcp.ringing.RingingService
import com.harshtandon.alarmmcp.ui.AlarmEditor
import com.harshtandon.alarmmcp.ui.AlarmListScreen
import com.harshtandon.alarmmcp.ui.theme.AgentAlarmTheme
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val alarms = (application as AgentAlarmApplication).alarms
    val assistantApproval = AssistantApproval(this)
    showRingingScreenWhileAlarmRings()
    setContent {
      AgentAlarmTheme {
        val current by alarms.current.collectAsStateWithLifecycle()
        var editing by rememberSaveable { mutableStateOf(false) }
        var guidingAfterSave by rememberSaveable { mutableStateOf(false) }
        var problem by remember { mutableStateOf<SaveResult?>(null) }
        val exactAlarmsAllowed by alarms.canScheduleExactAlarms.collectAsStateWithLifecycle()
        LifecycleResumeEffect(Unit) {
          alarms.refreshExactAlarmAccess()
          onPauseOrDispose {}
        }
        var guidingBeforePairing by rememberSaveable { mutableStateOf(false) }
        var pairing by rememberSaveable { mutableStateOf(false) }
        if (pairing) {
          BackHandler { pairing = false }
          Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.safeDrawingPadding()) {
              PairingScreen(
                origin = BuildConfig.WORKER_ORIGIN,
                noBackupFilesDir = applicationContext.noBackupFilesDir,
                onApproved = { assistantApproval.record() },
                onDone = { pairing = false },
              )
            }
          }
          return@AgentAlarmTheme
        }
        AlarmListScreen(
          alarms = current,
          onAddAlarm = { editing = true },
          onConnectAssistant =
            { guidingBeforePairing = true }.takeIf { BuildConfig.WORKER_ORIGIN.isNotEmpty() },
          banner = {
            // With nothing to ring and no assistant to schedule anything, nothing is blocked yet.
            val needed =
              assistantApproval.given || current.any { it.scheduledAt.isAfter(Instant.now()) }
            if (needed && !exactAlarmsAllowed) BlockedBanner { openExactAlarmSettings() }
          },
        )
        if (editing) {
          AlarmEditor(
            problem =
              problem.takeUnless {
                it == SaveResult.ExactAlarmAccessRequired && exactAlarmsAllowed
              },
            onAllowExactAlarms = { openExactAlarmSettings() },
            onSave = { at ->
              val result = alarms.save(at)
              if (result is SaveResult.Saved) {
                editing = false
                problem = null
                guidingAfterSave = true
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
        if (guidingBeforePairing) {
          AccessGuide(
            onFinished = {
              guidingBeforePairing = false
              pairing = true
            }
          )
        }
        if (guidingAfterSave) AccessGuide(onFinished = { guidingAfterSave = false })
      }
    }
  }

  /** The notification that opens the ringing screen may be blocked, so the app opens it too. */
  private fun showRingingScreenWhileAlarmRings() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        RingingService.isRinging.first { it }
        startActivity(Intent(this@MainActivity, RingingActivity::class.java))
      }
    }
  }
}
