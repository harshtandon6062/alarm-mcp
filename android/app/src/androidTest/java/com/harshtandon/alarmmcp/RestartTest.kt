package com.harshtandon.alarmmcp

import android.app.AlarmManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.TestPhone
import java.time.Instant
import java.time.temporal.ChronoUnit.HOURS
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The first half of a phone restart. CI restarts the phone straight after this case, and
 * devicetest.RestartRecoveryTest then checks what a person finds. Run only on a disposable emulator.
 */
@RunWith(AndroidJUnit4::class)
class RestartTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarms = (context.applicationContext as AgentAlarmApplication).alarms
  private val phone = TestPhone(context)

  @Test
  fun beforeARestartAlarmsAreSetSnoozedDisabledAndDueSoon() {
    phone.allowAlarmsAndNotifications()
    saved(Instant.now().plus(2, HOURS), "Wake up")
    alarms.setEnabled(saved(Instant.now().plus(3, HOURS), "Gym").id, false)

    // Rings for real and is snoozed from the lock screen, so the restart meets a snoozed alarm.
    phone.lock()
    requested(Instant.now().plusSeconds(5), "Coffee")
    phone.waitForText("Snooze", 20_000).click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    // Also removes the PIN, so Android tells apps it has started without anyone unlocking it.
    phone.unlock()

    // Both come due while CI restarts the phone, which takes far longer than this.
    val dueDuringRestart = Instant.now().plusSeconds(40)
    alarms.setEnabled(saved(dueDuringRestart, "Stretch").id, false)
    requested(dueDuringRestart, "Standup")

    assertEquals(
      setOf("Wake up", "Gym", "Coffee", "Stretch", "Standup"),
      alarms.current.value.map { it.label }.toSet(),
    )
    assertEquals(
      dueDuringRestart.toEpochMilli(),
      context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime,
    )
  }

  private fun saved(at: Instant, label: String): Alarm =
    (alarms.save(at, label) as SaveResult.Saved).alarm

  /** Requests an alarm as an assistant would. */
  private fun requested(at: Instant, label: String) {
    val request =
      Alarm(
        id = UUID.randomUUID().toString(),
        scheduledAt = at,
        label = label,
        requestId = UUID.randomUUID().toString(),
        createdBy = "assistant",
      )
    checkNotNull(alarms.answer(request)) { "The request was refused" }
  }
}
