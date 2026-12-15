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
    phone.tap("Allow exact alarms")
    phone.allowInSettings()

    phone.waitUntilGone(BLOCKED)
    assertEquals(ringsAt, phone.nextAlarm())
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
    const val BLOCKED = "Your alarms won’t ring"
  }
}
