package com.harshtandon.alarmmcp.ringing

import android.app.AlarmManager
import android.os.Process
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.alarm.Outcome
import java.time.Instant
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app's log never carries what a person or assistant wrote about an alarm (#26). */
@RunWith(AndroidJUnit4::class)
class PrivateLogTest {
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

  @Test
  fun anAssistantAlarmIsSetSnoozedAndDismissedWithoutItsDetailsInTheAppLog() {
    val request =
      Alarm(
        id = UUID.randomUUID().toString(),
        scheduledAt = Instant.now().plusSeconds(5),
        label = "PrivateLabel26a",
        requestId = UUID.randomUUID().toString(),
        createdBy = "assistant",
        externalSource = "calendar:PrivateSource26a",
        externalId = "PrivateEvent26a",
        referenceTime = Instant.now().plusSeconds(1805),
        offsetMinutes = 30,
        metadata = """{"note":"PrivateNote26a"}""",
      )
    phone.lock()
    checkNotNull(alarms.answer(request))

    // Wait for the controls, not the label, so the test's own screen queries never name it.
    composeRule.waitForText(phone, "Snooze")
    phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }
    composeRule.waitForText(phone, "Snooze").click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    val nextRing =
      checkNotNull(context.getSystemService(AlarmManager::class.java).nextAlarmClock).triggerTime
    phone.moveClockTo(Instant.ofEpochMilli(nextRing).minusSeconds(3))
    composeRule.waitForText(phone, "Dismiss").click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    assertEquals(
      Outcome.Completed,
      Alarms(context).recent.value.single { it.id == request.id }.outcome,
    )

    val log = phone.shell("logcat -d --pid=${Process.myPid()}")
    for (secret in
      listOf("PrivateLabel26a", "PrivateSource26a", "PrivateEvent26a", "PrivateNote26a", request.id))
      assertFalse("The app's log includes $secret", log.contains(secret))
  }
}
