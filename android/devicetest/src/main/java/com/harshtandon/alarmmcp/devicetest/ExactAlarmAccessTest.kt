package com.harshtandon.alarmmcp.devicetest

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Exact alarm access withdrawn in Android settings after an alarm was saved. */
@RunWith(AndroidJUnit4::class)
class ExactAlarmAccessTest {
  private val phone = Phone()

  @Before
  fun startFresh() {
    phone.startFresh()
    phone.allowExactAlarms()
    phone.allowNotifications()
  }

  @Test
  fun allowingExactAlarmsAgainWithTheAppClosedRestoresASavedAlarmOnce() {
    val ringsAt = saveAlarm()

    phone.denyExactAlarms()
    waitUntil("Android drops the alarm") { phone.scheduledRings() == 0 }
    assertNull(phone.nextAlarm())

    phone.allowExactAlarms()
    waitUntil("the alarm is scheduled again") { phone.nextAlarm() == ringsAt }
    assertEquals(1, phone.scheduledRings())
  }

  @Test
  fun aBannerOffersTheFixWhileASavedAlarmCannotRing() {
    val ringsAt = saveAlarm()
    assertFalse(phone.shows(BLOCKED))

    phone.denyExactAlarms()
    phone.openApp()
    phone.see(BLOCKED)
    assertFalse("Promised a ring while blocked", phone.shows(NEXT_ALARM))
    phone.tap("Allow exact alarms")
    phone.allowInSettings()

    phone.waitUntilGone(BLOCKED)
    phone.see(NEXT_ALARM)
    assertEquals(ringsAt, phone.nextAlarm())
    assertEquals(1, phone.scheduledRings())
  }

  @Test
  fun anAlarmThatCameDueWithoutAccessDoesNotRingLate() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()

    phone.atTime(ringsAt + 60_000) {
      phone.allowExactAlarms()
      phone.openApp()

      assertFalse("Rang late", phone.rings(withinMillis = 5_000))
      assertEquals(0, phone.scheduledRings())
      assertFalse("Nothing is left to fix", phone.shows(BLOCKED))
    }
  }

  @Test
  fun aSnoozedAlarmIsRestoredAtItsSnoozedTimeOnce() {
    val ringsAt = saveAlarm()
    phone.atTime(ringsAt - 3_000) {
      phone.tap("Snooze")
      waitUntil("the snooze is scheduled") { (phone.nextAlarm() ?: 0) > ringsAt }
      val snoozedUntil = phone.nextAlarm()

      phone.denyExactAlarms()
      waitUntil("Android drops the alarm") { phone.scheduledRings() == 0 }
      phone.openApp()
      phone.see(BLOCKED)

      phone.allowExactAlarms()
      waitUntil("the alarm is scheduled again") { phone.nextAlarm() == snoozedUntil }
      phone.openApp()
      phone.waitUntilGone(BLOCKED)
      assertEquals(1, phone.scheduledRings())
    }
  }

  @Test
  fun anEditWithoutAccessIsKeptUntilThePersonAllowsItAndSavesAgain() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()
    phone.openApp()
    phone.tapAlarm()
    phone.typeLabel("Airport")
    phone.tap("Save")
    phone.see("Your changes were not saved")
    phone.see("Airport")
    phone.tap("Allow exact alarms")
    phone.allowInSettings()

    phone.waitUntilGone("Your changes were not saved")
    waitUntil("the unchanged alarm is restored") { phone.nextAlarm() == ringsAt }
    phone.see("Airport")
    phone.tap("Save")
    phone.waitUntilGone("Edit alarm")
    phone.see("Airport")
    assertEquals(ringsAt, phone.nextAlarm())
    assertEquals(1, phone.scheduledRings())
    assertFalse(phone.shows(BLOCKED))
  }

  @Test
  fun anAlarmCannotBeTurnedOnWithoutAccessAndReturnedAccessLeavesItOff() {
    val ringsAt = saveAlarm()
    phone.tapSwitch()
    waitUntil("the ring is cancelled") { phone.scheduledRings() == 0 }
    phone.denyExactAlarms()
    phone.openApp()
    phone.tapSwitch()
    phone.see("This alarm is still off.")
    assertFalse(phone.isSwitchOn())

    phone.tap("Allow exact alarms")
    phone.allowInSettings()
    phone.openApp()
    assertFalse(phone.isSwitchOn())
    assertEquals(0, phone.scheduledRings())

    phone.tapSwitch()
    waitUntil("the alarm is scheduled") { phone.nextAlarm() == ringsAt }
    assertEquals(1, phone.scheduledRings())
  }

  @Test
  fun undoingADeletionWithoutAccessRestoresTheAlarmToRingOnceAccessReturns() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()
    phone.openApp()
    phone.tapAlarm()
    phone.tapIcon("Delete alarm")
    phone.waitUntilGone(BLOCKED)
    phone.tap("Undo")
    phone.see(BLOCKED)
    assertEquals(0, phone.scheduledRings())

    phone.tap("Allow exact alarms")
    phone.allowInSettings()
    waitUntil("the alarm is scheduled") { phone.nextAlarm() == ringsAt }
    assertEquals(1, phone.scheduledRings())
  }

  @Test
  fun anAlarmThatComesDueWithoutAccessIsReportedMissedWithTheFix() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()
    phone.device.pressHome()

    // Past the ten minutes Android may wait before a check that needs no exact alarm access.
    phone.atTime(ringsAt + 11 * 60_000) {
      assertMissedNoticeOffersTheFix()
      assertFalse("Rang late", phone.rings(withinMillis = 3_000))

      phone.openApp()
      phone.see("No alarms yet")
      assertFalse("A missed alarm still waits for access", phone.shows(BLOCKED))
      assertFalse(phone.shows(NEXT_ALARM))
    }
    phone.allowExactAlarms()
    phone.openApp()
    assertEquals("A missed alarm was scheduled again", 0, phone.scheduledRings())
  }

  @Test
  fun anAlarmThatComesDueWithoutAccessIsReportedMissedEvenWhileThePhoneDozes() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()
    phone.device.pressHome()

    phone.asleepInDoze {
      // Past the hour within which Android delivers a check that may run in Doze (#100).
      phone.atTime(ringsAt + 61 * 60_000) {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!phone.hasNotification(MISSED) && SystemClock.elapsedRealtime() < deadline) {
          SystemClock.sleep(1_000)
        }
        assertTrue("No missed alarm notice while the phone dozes", phone.hasNotification(MISSED))
        assertTrue("The notice does not offer the fix", phone.notificationOffers(ALLOW))
      }
    }
    assertFalse("Rang late", phone.rings(withinMillis = 3_000))
  }

  @Test
  fun withdrawingAccessWhileAnAlarmRingsReportsItMissedWithoutACrash() {
    val ringsAt = saveAlarm()
    phone.shell("logcat -b crash -c")
    phone.atTime(ringsAt - 3_000) {
      assertTrue("The alarm did not ring", phone.rings(withinMillis = 30_000))

      // Android stops the app, then restarts the ringing service and repeats its request.
      phone.denyExactAlarms()
      assertMissedNoticeOffersTheFix()
      assertFalse("Rang again without access", phone.rings(withinMillis = 3_000))
      val crashes = phone.shell("logcat -d -b crash")
      assertFalse("The app crashed: $crashes", Phone.APP in crashes)

      phone.openApp()
      phone.see("No alarms yet")
      assertFalse("A missed alarm still waits for access", phone.shows(BLOCKED))
    }
  }

  @Test
  fun withdrawingAccessLongAfterAnAlarmStartedRingingStillReportsItMissedPromptly() {
    val ringsAt = saveAlarm()
    phone.atTime(ringsAt - 3_000) {
      assertTrue("The alarm did not ring", phone.rings(withinMillis = 30_000))
      // Android waits at least twice as long as it has held a request before it restarts the
      // app, so the notice must not wait on how long the alarm has rung.
      SystemClock.sleep(40_000)

      phone.denyExactAlarms()
      assertMissedNoticeOffersTheFix()
      assertFalse("Rang again without access", phone.rings(withinMillis = 3_000))
    }
  }

  /** Checks the missed alarm notice and its fix in the shade, and always closes the shade. */
  private fun assertMissedNoticeOffersTheFix() {
    phone.device.openNotification()
    try {
      assertTrue("No missed alarm notice", phone.waitFor(MISSED, 60_000))
      assertTrue("The notice does not offer the fix", phone.notificationOffers(ALLOW))
    } finally {
      phone.device.pressHome()
    }
  }

  /** Saves the editor's suggested time, about an hour from now. */
  private fun saveAlarm(): Long {
    phone.openApp()
    phone.tapIcon("Add alarm")
    phone.tap("Save")
    phone.waitUntilGone("New alarm")
    assertEquals(1, phone.scheduledRings())
    return checkNotNull(phone.nextAlarm())
  }

  private companion object {
    const val BLOCKED = "Alarms won’t ring until"
    const val NEXT_ALARM = "Next alarm in"
    const val MISSED = "Missed alarm"
    const val ALLOW = "Allow exact alarms"
  }
}
