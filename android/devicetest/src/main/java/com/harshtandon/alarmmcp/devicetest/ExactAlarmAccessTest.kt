package com.harshtandon.alarmmcp.devicetest

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
  }
}
