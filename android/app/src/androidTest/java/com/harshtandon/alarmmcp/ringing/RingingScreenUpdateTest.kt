package com.harshtandon.alarmmcp.ringing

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

/**
 * Android can deliver alarms due together a moment apart, so the ringing screen may already be
 * open when the next one starts ringing. Run only on a disposable emulator.
 */
@RunWith(AndroidJUnit4::class)
class RingingScreenUpdateTest {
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
  fun anAlarmThatStartsRingingWhileTheScreenIsOpenJoinsIt() {
    phone.lock()
    ringSoon("Airport")
    composeRule.waitForText(phone, "Airport", 20_000)

    ringSoon("Take passport")

    composeRule.waitForText(phone, "Take passport", 20_000)
    composeRule.waitForText(phone, "Airport")
    composeRule.waitForText(phone, "Snooze all")
  }

  /** Requests an alarm as an assistant, due a few seconds from now. */
  private fun ringSoon(label: String) {
    val request =
      Alarm(
        id = UUID.randomUUID().toString(),
        scheduledAt = Instant.now().plusSeconds(5),
        label = label,
        requestId = UUID.randomUUID().toString(),
        createdBy = "assistant",
      )
    checkNotNull(alarms.answer(request))
  }
}
