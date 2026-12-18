package com.harshtandon.alarmmcp.ringing

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** [DEBUG-38] Temporary probe for #38. Never merged. */
@RunWith(AndroidJUnit4::class)
class VibrationProbeTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarms = (context.applicationContext as AgentAlarmApplication).alarms
  private val phone = TestPhone(context)

  @Before fun allowAccess() = phone.allowAlarmsAndNotifications()

  @After
  fun restorePhone() {
    phone.unlock()
    phone.restoreClock()
  }

  @Test fun tenUnattendedProbeC() = probe("C", 570_000)

  @Test fun tenUnattendedProbeD() = probe("D", 570_000)

  @Test fun tenUnattendedProbeE() = probe("E", 570_000)

  private fun probe(round: String, waitMillis: Long) {
    phone.lock()
    ringTogether("Airport", "Take passport")
    val asked = SystemClock.elapsedRealtime()
    try {
      phone.waitUntil("the alarm sound plays", 150_000) { phone.alarmSoundsPlaying() > 0 }
    } finally {
      log(round, "sound wait ${SystemClock.elapsedRealtime() - asked} ms; ringing=${RingingService.ringing.value.size}")
      phone.shell("dumpsys alarm").lines().filter { "alarmmcp" in it }.take(20).forEach { log(round, "alarm | $it") }
    }
    val started = SystemClock.elapsedRealtime()
    log(round, "playing; vibrating=${phone.isVibrating()}")
    if (waitMillis > 0) SystemClock.sleep(waitMillis)
    phone.waitUntil("the alarm sound stops", 700_000) { phone.alarmSoundsPlaying() == 0 }
    val stoppedAt = SystemClock.elapsedRealtime()
    val dump = phone.shell("dumpsys vibrator_manager")
    val vibrating = "currentState = VIBRATING" in dump
    log(round, "sound stopped after ${stoppedAt - started} ms; dump took ${SystemClock.elapsedRealtime() - stoppedAt} ms; VIBRATING=$vibrating")
    dump.lines().forEach { log(round, "dump | $it") }
    // How long any vibration lasts after the sound stops.
    var last = vibrating
    val deadline = SystemClock.elapsedRealtime() + 4_000
    while (SystemClock.elapsedRealtime() < deadline) {
      val now = "currentState = VIBRATING" in phone.shell("dumpsys vibrator_manager")
      if (now != last) log(round, "+${SystemClock.elapsedRealtime() - stoppedAt} ms VIBRATING=$now")
      last = now
      SystemClock.sleep(50)
    }
    log(round, "after 4 s VIBRATING=$last")
    phone.shell("dumpsys vibrator_manager").lines().forEach { log(round, "late | $it") }
    phone.shell("dumpsys notification --noredact").lines()
      .filter { "missed" in it || "vibrat" in it.lowercase() || "mVibrat" in it }
      .take(40)
      .forEach { log(round, "notif | $it") }
    phone.shell("dumpsys audio").lines().filter { "ringer mode" in it.lowercase() }.forEach { log(round, "audio | $it") }
    phone.unlock()
  }

  private fun log(round: String, text: String) = Log.i("Probe38", "[DEBUG-38] $round $text")

  private fun ringTogether(vararg labels: String) {
    val at = Instant.now().plusSeconds(5)
    labels.forEach {
      alarms.answer(
        Alarm(
          id = UUID.randomUUID().toString(),
          scheduledAt = at,
          label = it,
          requestId = UUID.randomUUID().toString(),
          createdBy = "assistant",
        )
      )
    }
  }
}
