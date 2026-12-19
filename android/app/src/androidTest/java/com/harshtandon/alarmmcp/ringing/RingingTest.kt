package com.harshtandon.alarmmcp.ringing

import android.app.AlarmManager
import android.graphics.Color
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.alarm.Outcome
import com.harshtandon.alarmmcp.alarm.Receipt
import java.time.Instant
import java.util.Date
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What a person sees, hears and can do while alarms ring. Run only on a disposable emulator. */
@RunWith(AndroidJUnit4::class)
class RingingTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarms = (context.applicationContext as AgentAlarmApplication).alarms
  private val phone = TestPhone(context)
  private val receipts = mutableMapOf<Alarm, Receipt>()

  @Before fun allowAccess() = phone.allowAlarmsAndNotifications()

  @After
  fun restorePhone() {
    phone.unlock()
    phone.restoreClock()
  }

  @Test
  fun alarmsDueTogetherShareOneSoundAndScreenAndAreDismissedTogether() {
    phone.lock()
    ringTogether("Airport", "Take passport")

    composeRule.waitForText(phone, "Airport")
    composeRule.waitForText(phone, "Take passport")
    phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }
    assertEquals("Alarms due together must share one sound", 1, phone.alarmSoundsPlaying())

    composeRule.waitForText(phone, "Dismiss all").click()

    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    assertTrue("Dismissing must not unlock the phone", phone.isLocked)
    assertEquals(
      mapOf("Airport" to Outcome.Completed, "Take passport" to Outcome.Completed),
      savedOutcomes(),
    )
    assertReceiptsUnchanged()
    phone.unlock()
    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("No alarms yet", substring = true).fetchSemanticsNodes().size == 1
    }
  }

  @Test
  fun fallbackSoundDiagnosticsKeepPrivateFilenamesOutOfTheLog() {
    val saved = phone.shell("settings get system alarm_alert").trim()
    try {
      phone.shell("settings put system alarm_alert file:///data/local/tmp/PrivateChime26.ogg")
      phone.lock()
      ringTogether("PrivateLabel26")
      phone.waitForText("PrivateLabel26")
      phone.waitUntil("a fallback sound plays") { phone.alarmSoundsPlaying() > 0 }
      phone.waitForText("Dismiss").click()
      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }

      val pid = android.os.Process.myPid()
      val warnings = phone.shell("logcat -d --pid=$pid -s RingingService:W")
      assertTrue("Expected a failed default sound diagnostic", warnings.contains("Default sound"))
      assertFalse("Sound filename leaked", warnings.contains("PrivateChime26"))
      assertFalse("Alarm label leaked", warnings.contains("PrivateLabel26"))
    } finally {
      if (saved == "null" || saved.isEmpty()) phone.shell("settings delete system alarm_alert")
      else phone.shell("settings put system alarm_alert $saved")
    }
  }

  /** A new phone chooses its default sounds only after it has scanned them, minutes after it starts. */
  @Test
  fun anAlarmRingsAloudBeforeThePhoneHasChosenItsDefaultSounds() {
    phone.withoutDefaultSounds {
      phone.lock()
      ringTogether("Airport")

      phone.waitForText("Airport")
      phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }
      assertEquals(1, phone.alarmSoundsPlaying())

      phone.waitForText("Dismiss").click()
      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    }
  }

  @Test
  fun snoozingPostponesTheWholeGroupByTenMinutesAgainAndAgain() {
    phone.lock()
    ringTogether("Airport", "Take passport")

    repeat(3) { round ->
      // Moved here, not after the last snooze, so no alarm is about to ring over the PIN entry at the end.
      if (round > 0) phone.moveClockTo(nextRing().minusSeconds(3))
      val snoozeAll = composeRule.waitForText(phone, "Snooze all", 20_000)
      composeRule.waitForText(phone, "Airport")
      composeRule.waitForText(phone, "Take passport")
      val before = Instant.now()
      snoozeAll.click()
      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }

      val nextRing = nextRing()
      assertFalse("$nextRing is early", nextRing.isBefore(before.plusSeconds(600)))
      assertFalse("$nextRing is late", nextRing.isAfter(Instant.now().plusSeconds(600)))
      assertReceiptsUnchanged()
    }
  }

  @Test
  fun snoozedAlarmsStayInTheListWithTheirNextRing() {
    phone.lock()
    ringTogether("Airport", "Take passport")
    composeRule.waitForText(phone, "Snooze all").click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }

    phone.unlock()

    val shown = DateFormat.getTimeFormat(context).format(Date.from(nextRing()))
    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("Snoozed", substring = true).fetchSemanticsNodes().size == 2
    }
    composeRule.onAllNodesWithText(shown).assertCountEquals(2)
  }

  @Test
  fun eitherVolumeButtonSnoozesTheLockedPhone() {
    phone.lock()
    ringTogether("Airport")

    listOf(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP).forEachIndexed { round, button ->
      if (round > 0) phone.moveClockTo(nextRing().minusSeconds(3))
      composeRule.waitForText(phone, "Airport", 20_000)
      phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }
      val before = Instant.now()
      phone.device.pressKeyCode(button)

      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertFalse("Snoozed for under ten minutes", nextRing().isBefore(before.plusSeconds(600)))
    }
  }

  @Test
  fun backLeavesTheAlarmRingingWithItsControls() {
    phone.lock()
    ringTogether("Airport")
    composeRule.waitForText(phone, "Airport")
    phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }

    phone.device.pressBack()

    SystemClock.sleep(3_000)
    assertEquals(1, phone.alarmSoundsPlaying())
    composeRule.waitForText(phone, "Snooze")
    composeRule.waitForText(phone, "Dismiss")
  }

  @Test
  fun theNotificationSnoozesAndDismissesWhileAnotherAppIsOpen() {
    phone.device.pressHome()
    ringTogether("Airport", "Take passport")

    composeRule.waitForText(phone, "Airport, Take passport")
    phone.waitUntil("the alarm sound plays") { phone.alarmSoundsPlaying() > 0 }
    val before = Instant.now()
    composeRule.waitForText(phone, "Snooze all").click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    assertFalse("Snoozed for under ten minutes", nextRing().isBefore(before.plusSeconds(600)))

    phone.moveClockTo(nextRing().minusSeconds(3))
    composeRule.waitForText(phone, "Airport, Take passport")
    composeRule.waitForText(phone, "Dismiss all").click()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
    assertNull(context.getSystemService(AlarmManager::class.java).nextAlarmClock)
  }

  /** Takes ten real minutes, because the ringing time must not depend on the phone's clock. */
  @Test
  fun tenUnattendedMinutesStopTheGroupAndReportEachAlarmMissed() {
    phone.lock()
    ringTogether("Airport", "Take passport")
    phone.waitUntil("the alarm sound plays", 20_000) { phone.alarmSoundsPlaying() > 0 }
    val started = SystemClock.elapsedRealtime()

    SystemClock.sleep(570_000)
    assertEquals("Stopped before ten minutes", 1, phone.alarmSoundsPlaying())
    phone.waitUntil("the alarm sound stops", 45_000) { phone.alarmSoundsPlaying() == 0 }
    val rangFor = SystemClock.elapsedRealtime() - started
    assertTrue("Rang for only $rangFor ms", rangFor >= 595_000)
    assertFalse("The phone still vibrates", phone.isVibrating())
    assertEquals(
      mapOf("Airport" to Outcome.Missed, "Take passport" to Outcome.Missed),
      savedOutcomes(),
    )
    assertReceiptsUnchanged()

    phone.unlock()
    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("No alarms yet", substring = true).fetchSemanticsNodes().size == 1
    }
    phone.device.openNotification()
    try {
      composeRule.waitForText(phone, "Missed alarm")
      phone.waitForTextContaining("Airport")
      phone.waitForTextContaining("Take passport")
    } finally {
      // Close the shade so the next test cannot find these labels in it.
      phone.device.pressHome()
    }
  }

  @Test
  fun theRingingScreenIsDarkEvenWhenThePhoneUsesLightAppearance() {
    phone.shell("cmd uimode night no")
    phone.lock()
    ringTogether("Airport")
    composeRule.waitForText(phone, "Airport")

    val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    val background = screen.getPixel(screen.width / 2, screen.height / 8)

    assertTrue("The background is light", Color.luminance(background) < 0.1f)
  }

  /** Outcomes as the app reads them after a restart. */
  private fun savedOutcomes() = Alarms(context).recent.value.associate { it.label to it.outcome }

  private fun nextRing(): Instant =
    Instant.ofEpochMilli(
      checkNotNull(context.getSystemService(AlarmManager::class.java).nextAlarmClock) {
          "Nothing is scheduled"
        }
        .triggerTime
    )

  /** What the assistant was told about its requests must survive whatever happens to the alarms. */
  private fun assertReceiptsUnchanged() {
    assertEquals(receipts.values.toSet(), Alarms(context).undelivered().toSet())
    val before = alarms.current.value
    receipts.forEach { (request, receipt) -> assertEquals(receipt, alarms.answer(request)) }
    assertEquals("A repeated request changed the list", before, alarms.current.value)
  }

  /** Requests alarms as an assistant, due at the same instant a few seconds from now. */
  private fun ringTogether(vararg labels: String?) {
    val at = Instant.now().plusSeconds(5)
    labels.forEach {
      val request =
        Alarm(
          id = UUID.randomUUID().toString(),
          scheduledAt = at,
          label = it,
          requestId = UUID.randomUUID().toString(),
          createdBy = "assistant",
        )
      receipts[request] = checkNotNull(alarms.answer(request))
    }
  }
}
