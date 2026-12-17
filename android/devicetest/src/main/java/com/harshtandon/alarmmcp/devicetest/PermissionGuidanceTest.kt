package com.harshtandon.alarmmcp.devicetest

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What a first-time user sees on an Android version that starts with every access missing. */
@RunWith(AndroidJUnit4::class)
class PermissionGuidanceTest {
  private val phone = Phone()

  @Before
  fun startFresh() {
    phone.startFresh()
    phone.denyFullScreen()
  }

  @Test
  fun theFirstSaveExplainsEachMissingPermissionInTurn() {
    phone.openApp()
    phone.see("No alarms yet")
    assertFalse(phone.shows("Android"))

    phone.tapIcon("Add alarm")
    phone.tap("Save")
    phone.see("This alarm was not saved")
    phone.tap("Allow exact alarms")
    phone.allowInSettings()
    phone.waitUntilGone("This alarm was not saved")
    phone.tap("Save")

    phone.see(NOTIFICATIONS)
    phone.tap("Continue")
    phone.allowInNotificationRequest()

    phone.see(FULL_SCREEN)
    phone.tap("Open settings")
    phone.allowInSettings()

    phone.waitUntilGone(FULL_SCREEN)
    phone.waitUntilGone("No alarms yet")
    assertEquals(1, phone.scheduledRings())
  }

  @Test
  fun decliningNotificationsKeepsTheAlarmAndExplainsTheLimitationOnce() {
    phone.allowExactAlarms()
    phone.openApp()
    saveSuggestedAlarm()

    phone.see(NOTIFICATIONS)
    phone.tap("Continue")
    phone.declineInNotificationRequest()
    phone.see("Alarms will still ring. To dismiss one, you’ll need to open Agent Alarm.")
    phone.tap("OK")
    phone.waitUntilGone(NOTIFICATIONS)
    assertEquals(1, phone.scheduledRings())

    saveSuggestedAlarm()
    assertNothingIsAsked()
    assertEquals(2, phone.scheduledRings())
  }

  @Test
  fun decliningFullScreenAccessKeepsTheAlarmAndExplainsTheLimitationOnce() {
    phone.allowExactAlarms()
    phone.allowNotifications()
    phone.openApp()
    saveSuggestedAlarm()

    phone.see(FULL_SCREEN)
    phone.tap("Not now")
    phone.see("Alarms will still ring and show a notification with Snooze and Dismiss buttons.")
    phone.tap("OK")
    phone.waitUntilGone(FULL_SCREEN)
    assertEquals(1, phone.scheduledRings())

    saveSuggestedAlarm()
    assertNothingIsAsked()
  }

  @Test
  fun theFirstConnectionExplainsMissingPermissionsBeforePairing() {
    phone.openApp()
    phone.tap("Connect assistant")

    declineExactAlarms()
    phone.see(NOTIFICATIONS)
    phone.tap("Not now")
    phone.tap("OK")
    phone.see("Connect Claude")

    // Only the access that blocks scheduling is explained again.
    phone.tap("Back")
    phone.tap("Connect assistant")
    declineExactAlarms()
    phone.see("Connect Claude")
    assertFalse(phone.shows(NOTIFICATIONS))
    phone.device.pressBack()
    phone.see("No alarms yet")

    phone.allowExactAlarms()
    saveSuggestedAlarm()
    assertNothingIsAsked()
  }

  private fun declineExactAlarms() {
    phone.see("Let alarms ring on time?")
    phone.tap("Not now")
    phone.see("no alarms can be set until you allow exact alarms")
    phone.tap("OK")
  }

  private fun saveSuggestedAlarm() {
    phone.tapIcon("Add alarm")
    phone.tap("Save")
    phone.waitUntilGone("New alarm")
  }

  /** Full-screen access is pointless without notifications, so declining one settles both. */
  private fun assertNothingIsAsked() {
    phone.device.waitForIdle()
    assertFalse(phone.shows(NOTIFICATIONS))
    assertFalse(phone.shows(FULL_SCREEN))
  }

  private companion object {
    const val NOTIFICATIONS = "Show alarm notifications?"
    const val FULL_SCREEN = "Show alarms over the lock screen?"
  }
}
