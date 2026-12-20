package com.harshtandon.alarmmcp.devicetest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A ringing alarm when Android withholds the ringing screen (#25): full-screen access or
 * notifications turned off in Android settings after an alarm was saved. Locks the phone with a
 * test PIN and removes it again. Run only on a disposable emulator.
 */
@RunWith(AndroidJUnit4::class)
class LockedNotificationTest {
  private val phone = Phone()

  @Before
  fun startFresh() {
    phone.startFresh()
    phone.allowExactAlarms()
    phone.allowNotifications()
  }

  @After
  fun restorePhone() {
    phone.unlock()
    phone.device.pressHome()
  }

  /** The notification explains that it lets a person dismiss an alarm from the lock screen. */
  @Test
  fun withoutFullScreenAccessTheLockedPhonesNotificationDismissesWithoutThePin() {
    val ringsAt = saveAlarm()
    phone.denyFullScreen()
    phone.lock()
    phone.atTime(ringsAt - 3_000) {
      waitUntil("the alarm sounds", 30_000) { phone.alarmSoundsPlaying() > 0 }

      tapInTheLockedPhonesNotification(DISMISS)

      waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertFalse("Dismissing asked for the PIN", phone.asksForPin())
      assertTrue("Dismissing unlocked the phone", phone.isLocked)
      assertNull("The alarm is still set", phone.nextAlarm())
    }
  }

  @Test
  fun withoutFullScreenAccessTheLockedPhonesNotificationSnoozesWithoutThePin() {
    val ringsAt = saveAlarm()
    phone.denyFullScreen()
    phone.lock()
    phone.atTime(ringsAt - 3_000) {
      waitUntil("the alarm sounds", 30_000) { phone.alarmSoundsPlaying() > 0 }
      val tapped = System.currentTimeMillis()

      tapInTheLockedPhonesNotification(SNOOZE)

      waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertFalse("Snoozing asked for the PIN", phone.asksForPin())
      assertTrue("Snoozing unlocked the phone", phone.isLocked)
      val next = checkNotNull(phone.nextAlarm()) { "The snoozed alarm is not set" }
      assertTrue("Snoozed for under ten minutes", next >= tapped + 600_000)
    }
  }

  /** Opening the ringing screen from the notification shows its controls over the lock screen. */
  @Test
  fun withoutFullScreenAccessTappingTheLockedPhonesNotificationShowsTheRingingScreenWithoutThePin() {
    val ringsAt = saveAlarm()
    phone.denyFullScreen()
    phone.lock()
    phone.atTime(ringsAt - 3_000) {
      waitUntil("the alarm sounds", 30_000) { phone.alarmSoundsPlaying() > 0 }

      openTheLockedPhonesNotifications()
      val notification = By.pkg(SYSTEM_UI).text(RINGING)
      checkNotNull(phone.device.wait(Until.findObject(notification), 10_000)) {
          "No ringing notification on the lock screen"
        }
        .click()

      val screen = phone.device.wait(Until.findObject(By.pkg(Phone.APP).text(DISMISS)), 10_000)
      assertFalse("Opening the alarm asked for the PIN", phone.asksForPin())
      checkNotNull(screen) { "The ringing screen did not open" }.click()
      waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertTrue("Dismissing unlocked the phone", phone.isLocked)
    }
  }

  /** Android stops the app when notifications are withdrawn. The saved alarm must still ring. */
  @Test
  fun afterNotificationsAreTurnedOffAnAlarmStillRingsAndOpeningTheAppStopsIt() {
    val ringsAt = saveAlarm()
    phone.device.pressHome()
    phone.shell("pm revoke ${Phone.APP} android.permission.POST_NOTIFICATIONS")
    assertEquals("Withdrawing notifications dropped the alarm", ringsAt, phone.nextAlarm())

    phone.atTime(ringsAt - 3_000) {
      waitUntil("the alarm sounds", 30_000) { phone.alarmSoundsPlaying() > 0 }

      phone.openApp()
      phone.tap(DISMISS)

      waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertNull("The alarm is still set", phone.nextAlarm())
    }
  }

  /** Wakes the locked phone and pulls down its notifications, as a person would. */
  private fun openTheLockedPhonesNotifications() {
    phone.device.wakeUp()
    phone.device.openNotification()
    phone.device.waitForIdle()
  }

  /** Taps a button of the ringing notification on the lock screen, expanding it if needed. */
  private fun tapInTheLockedPhonesNotification(action: String) {
    openTheLockedPhonesNotifications()
    val button = By.pkg(SYSTEM_UI).text(Pattern.compile(action, Pattern.CASE_INSENSITIVE))
    if (!phone.device.wait(Until.hasObject(button), 5_000)) {
      val ringing =
        checkNotNull(phone.device.wait(Until.findObject(By.pkg(SYSTEM_UI).text(RINGING)), 10_000)) {
          "No ringing notification on the lock screen"
        }
      // Expand only this notification, not another one that happens to be in the shade.
      var row = ringing
      while (row.parent != null && !row.hasObject(EXPAND)) row = row.parent
      checkNotNull(row.findObject(EXPAND)) { "The ringing notification cannot be expanded" }.click()
    }
    checkNotNull(phone.device.wait(Until.findObject(button), 10_000)) {
        "The notification on the lock screen offers no $action"
      }
      .click()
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
    const val SYSTEM_UI = "com.android.systemui"
    const val RINGING = "Alarm ringing"
    const val DISMISS = "Dismiss"
    const val SNOOZE = "Snooze"
    val EXPAND = By.res("android", "expand_button")
  }
}
