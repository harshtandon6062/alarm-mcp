package com.harshtandon.alarmmcp.devicetest

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a person finds after the phone restarts. RestartTest in the app sets the alarms up, and CI
 * restarts the phone between the two. Only for that order on a disposable emulator.
 */
@RunWith(AndroidJUnit4::class)
class RestartRecoveryTest {
  private val phone = Phone()

  @Test
  fun afterARestartOnlyFutureRingsReturnAndMissedAlarmsOnlyNotify() {
    // Checked before the app opens, because opening it also gives Android the alarms back.
    // Android tells apps one after another that it has started, which takes minutes on this emulator.
    val deadline = SystemClock.elapsedRealtime() + 5 * 60_000
    while (phone.receiverAlarms("RTC_WAKEUP") < 2 || phone.receiverAlarms("RTC") < 1) {
      if (SystemClock.elapsedRealtime() > deadline) break
      SystemClock.sleep(1_000)
    }
    val now = System.currentTimeMillis()
    val tags = phone.alarmTags()
    assertEquals("Rings for Wake up and the snoozed Coffee in $tags", 2, phone.receiverAlarms("RTC_WAKEUP"))
    assertEquals("A silent skip for Gym in $tags", 1, phone.receiverAlarms("RTC"))
    val next = checkNotNull(phone.nextAlarm()) { "No alarm is set after the restart" }
    assertTrue("The snoozed alarm does not ring next", next > now && next <= now + 10 * 60_000)
    assertFalse("An alarm rang late", phone.rings(5_000))

    phone.device.openNotification()
    phone.see("Missed alarm")
    phone.see("Standup")
    assertEquals(1, phone.device.findObjects(By.text("Missed alarm")).size)
    assertFalse("The disabled alarm was reported", phone.shows("Stretch"))
    phone.device.pressHome()

    phone.openApp()
    listOf("Wake up", "Coffee", "Gym", "Snoozed").forEach(phone::see)
    assertFalse("A missed alarm is still listed", phone.shows("Standup"))
    assertFalse("A passed disabled alarm is still listed", phone.shows("Stretch"))
    assertEquals("Opening the app added rings", 2, phone.receiverAlarms("RTC_WAKEUP"))
  }
}
