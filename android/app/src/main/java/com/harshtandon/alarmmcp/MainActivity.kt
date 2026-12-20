package com.harshtandon.alarmmcp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.harshtandon.alarmmcp.access.AccessGuide
import com.harshtandon.alarmmcp.access.BlockedBanner
import com.harshtandon.alarmmcp.access.MutedVolumeBanner
import com.harshtandon.alarmmcp.access.openExactAlarmSettings
import com.harshtandon.alarmmcp.access.openSoundSettings
import com.harshtandon.alarmmcp.access.watchAlarmVolume
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.delivery.fetchCommands
import com.harshtandon.alarmmcp.pairing.PairingClient
import com.harshtandon.alarmmcp.pairing.AssistantsScreen
import com.harshtandon.alarmmcp.pairing.PairingScreen
import com.harshtandon.alarmmcp.ringing.RingingActivity
import com.harshtandon.alarmmcp.ringing.RingingService
import com.harshtandon.alarmmcp.ringing.reportMissedAlarms
import com.harshtandon.alarmmcp.settings.AboutLinks
import com.harshtandon.alarmmcp.settings.Appearance
import com.harshtandon.alarmmcp.settings.AppearanceSetting
import com.harshtandon.alarmmcp.settings.SettingsList
import com.harshtandon.alarmmcp.ui.AlarmEditor
import com.harshtandon.alarmmcp.ui.AlarmListScreen
import com.harshtandon.alarmmcp.ui.Notice
import com.harshtandon.alarmmcp.ui.collectOnMainThread
import com.harshtandon.alarmmcp.ui.rememberPhoneClock
import com.harshtandon.alarmmcp.ui.theme.AgentAlarmTheme
import com.harshtandon.alarmmcp.ui.timeUntil
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // Keeps the status bar icons readable in light and dark appearance.
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    val alarms = (application as AgentAlarmApplication).alarms
    val alarmVolume = (application as AgentAlarmApplication).alarmVolume
    showRingingScreenWhileAlarmRings()
    val appearances = AppearanceSetting(this)
    setContent {
      var appearance by remember { mutableStateOf(appearances.read()) }
      val dark =
        when (appearance) {
          Appearance.System -> isSystemInDarkTheme()
          Appearance.Light -> false
          Appearance.Dark -> true
        }
      // The status and navigation bar icons follow the app's appearance, not only the phone's.
      LaunchedEffect(dark) {
        enableEdgeToEdge(
          SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
          SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
        )
      }
      AgentAlarmTheme(dark = dark) {
        val current by alarms.current.collectOnMainThread()
        var editing by rememberSaveable { mutableStateOf(false) }
        var guidingAfterSave by rememberSaveable { mutableStateOf(false) }
        var editingId by rememberSaveable { mutableStateOf<String?>(null) }
        var reusingId by rememberSaveable { mutableStateOf<String?>(null) }
        val recent by alarms.recent.collectOnMainThread()
        var saved by remember { mutableStateOf<Alarm?>(null) }
        var problem by remember { mutableStateOf<SaveResult?>(null) }
        val deleted by alarms.deleted.collectOnMainThread()
        var notice by remember { mutableStateOf<Notice?>(null) }
        fun say(text: Int, action: Int? = null, onAction: () -> Unit = {}) {
          notice =
            Notice(getString(text), action?.let(::getString)) { chosen ->
              notice = null
              if (chosen) onAction()
            }
        }
        fun delete(id: String) {
          saved = null
          notice = null
          alarms.delete(id)
        }
        val exactAlarmsAllowed by alarms.canScheduleExactAlarms.collectOnMainThread()
        val alarmVolumeMuted by alarmVolume.muted.collectOnMainThread()
        // Read again when the app returns and whenever Android changes the volume meanwhile.
        LifecycleResumeEffect(Unit) {
          val receiver = watchAlarmVolume(alarmVolume)
          onPauseOrDispose { unregisterReceiver(receiver) }
        }
        val clock by rememberPhoneClock()
        LaunchedEffect(clock) {
          alarms.skipPassed()
          alarms.dropExpiredRecent()
        }
        LifecycleResumeEffect(Unit) {
          reportMissedAlarms(this@MainActivity, alarms)
          fetchCommands(this@MainActivity, register = true)
          onPauseOrDispose {}
        }
        var guidingBeforePairing by rememberSaveable { mutableStateOf(false) }
        var pairing by rememberSaveable { mutableStateOf(false) }
        var managingAssistants by rememberSaveable { mutableStateOf(false) }
        var inSettings by rememberSaveable { mutableStateOf(false) }
        val paired = remember(pairing, managingAssistants, inSettings) { hasPairedAssistant() }
        val anyAssistant = remember(pairing, managingAssistants, inSettings) { hasAnyAssistant() }
        if (managingAssistants && !pairing) {
          BackHandler { managingAssistants = false }
          Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.safeDrawingPadding()) {
              AssistantsScreen(
                origin = BuildConfig.WORKER_ORIGIN,
                noBackupFilesDir = applicationContext.noBackupFilesDir,
                onConnect = {
                  managingAssistants = false
                  inSettings = false
                  guidingBeforePairing = true
                },
                onDone = { managingAssistants = false },
              )
            }
          }
          return@AgentAlarmTheme
        }
        if (pairing) {
          BackHandler { pairing = false }
          Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.safeDrawingPadding()) {
              PairingScreen(
                origin = BuildConfig.WORKER_ORIGIN,
                noBackupFilesDir = applicationContext.noBackupFilesDir,
                onDone = { pairing = false },
              )
            }
          }
          return@AgentAlarmTheme
        }
        if (inSettings) {
          BackHandler { inSettings = false }
          Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.safeDrawingPadding()) {
              val canConnect = BuildConfig.WORKER_ORIGIN.isNotEmpty()
              SettingsList(
                appearance = appearance,
                onAppearance = {
                  appearance = it
                  appearances.write(it)
                },
                version = BuildConfig.VERSION_NAME,
                links =
                  AboutLinks(
                    privacy = BuildConfig.PRIVACY_URL,
                    terms = BuildConfig.TERMS_URL,
                    help = BuildConfig.HELP_URL,
                    report = BuildConfig.REPORT_URL,
                  ),
                onOpenLink = ::openLink,
                onPermissions = ::openAppSettings,
                onAssistants = { managingAssistants = true }.takeIf { canConnect },
                onConnectionInstructions =
                  {
                      inSettings = false
                      guidingBeforePairing = true
                    }
                    .takeIf { canConnect },
                onBack = { inSettings = false },
              )
            }
          }
          return@AgentAlarmTheme
        }
        val savedNotice =
          remember(saved, guidingAfterSave) {
            // A permission explanation would cover this, so confirm the alarm after it.
            saved?.takeUnless { guidingAfterSave }?.let {
              Notice(getString(R.string.alarm_set, timeUntil(it.nextRing, Instant.now()))) {
                saved = null
              }
            }
          }
        val undoNotice =
          remember(deleted) {
            deleted?.let { alarm ->
              Notice(getString(R.string.alarm_deleted), getString(R.string.undo)) { undo ->
                if (!undo) return@Notice alarms.forgetDeleted(alarm)
                when (alarms.undoDelete()) {
                  SaveResult.NotInFuture -> say(R.string.undo_passed)
                  SaveResult.SchedulingUnavailable -> say(R.string.undo_unavailable)
                  SaveResult.TooManyAlarms -> say(R.string.undo_too_many)
                  // The banner says that no alarm can ring.
                  SaveResult.ExactAlarmAccessRequired -> Unit
                  is SaveResult.Saved, null -> Unit
                }
              }
            }
          }
        AlarmListScreen(
          alarms = current,
          alarmsCanRing = exactAlarmsAllowed,
          onAddAlarm = {
            editingId = null
            reusingId = null
            editing = true
          },
          onEditAlarm = {
            editingId = it.id
            reusingId = null
            editing = true
          },
          onToggleAlarm = { alarm, on ->
            when (alarms.setEnabled(alarm.id, on)) {
              SaveResult.NotInFuture -> say(R.string.turn_on_passed)
              SaveResult.SchedulingUnavailable -> say(R.string.turn_on_unavailable)
              SaveResult.TooManyAlarms -> say(R.string.turn_on_too_many)
              SaveResult.ExactAlarmAccessRequired ->
                say(R.string.turn_on_needs_exact_alarms, R.string.allow_exact_alarms) {
                  openExactAlarmSettings()
                }
              is SaveResult.Saved, null -> Unit
            }
          },
          onDeleteAlarm = { delete(it.id) },
          onConnectAssistant =
            { guidingBeforePairing = true }.takeIf { BuildConfig.WORKER_ORIGIN.isNotEmpty() },
          assistantsConnected = anyAssistant,
          onOpenSettings = { inSettings = true },
          // Undo is offered again after a newer message.
          notice = savedNotice ?: notice ?: undoNotice,
          banner = {
            // With nothing to ring and no assistant to schedule anything, nothing is blocked yet.
            val needed = paired || current.any { it.enabled && it.nextRing.isAfter(clock.now) }
            // One problem at a time, the one that stops alarms ringing at all first.
            if (needed && !exactAlarmsAllowed) BlockedBanner { openExactAlarmSettings() }
            else if (needed && alarmVolumeMuted) {
              MutedVolumeBanner { if (!alarmVolume.unmute()) openSoundSettings() }
            }
          },
          recent = recent,
          onReuseAlarm = {
            editingId = null
            reusingId = it.id
            editing = true
          },
        )
        if (editing) {
          AlarmEditor(
            alarm = current.firstOrNull { it.id == editingId },
            problem =
              problem.takeUnless {
                it == SaveResult.ExactAlarmAccessRequired && exactAlarmsAllowed
              },
            onAllowExactAlarms = { openExactAlarmSettings() },
            onSave = { at, label ->
              val result =
                editingId?.let { alarms.edit(it, at, label) } ?: alarms.save(at, label)
              if (result is SaveResult.Saved) {
                editing = false
                problem = null
                if (result.alarm.enabled) {
                  saved = result.alarm
                  guidingAfterSave = true
                } else {
                  say(R.string.alarm_saved_off)
                }
              } else {
                problem = result
              }
            },
            onDelete = {
              editing = false
              problem = null
              editingId?.let(::delete)
            },
            onCancel = {
              editing = false
              problem = null
            },
            // Only the time and label come along. The new alarm is the person's own.
            reused = recent.firstOrNull { it.id == reusingId }.takeIf { editingId == null },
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

  private fun openLink(address: String) {
    try {
      startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    } catch (_: ActivityNotFoundException) {
      // No browser on this phone. Settings stays open.
    }
  }

  private fun openAppSettings() {
    startActivity(
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
    )
  }

  /** Connected or still being disconnected, so the list of assistants has something to show. */
  private fun hasAnyAssistant(): Boolean =
    BuildConfig.WORKER_ORIGIN.isNotEmpty() &&
      PairingClient(BuildConfig.WORKER_ORIGIN, applicationContext.noBackupFilesDir)
        .assistants().isNotEmpty()

  private fun hasPairedAssistant(): Boolean =
    BuildConfig.WORKER_ORIGIN.isNotEmpty() &&
      PairingClient(BuildConfig.WORKER_ORIGIN, applicationContext.noBackupFilesDir).paired()

  /** The notification that opens the ringing screen may be blocked, so the app opens it too. */
  private fun showRingingScreenWhileAlarmRings() {
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        RingingService.ringing.first { it.isNotEmpty() }
        startActivity(Intent(this@MainActivity, RingingActivity::class.java))
      }
    }
  }
}

// Android's own scrims behind the navigation bar, as `enableEdgeToEdge` uses by default.
private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
