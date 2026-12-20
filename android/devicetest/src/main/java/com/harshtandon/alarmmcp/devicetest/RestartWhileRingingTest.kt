package com.harshtandon.alarmmcp.devicetest

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android stops and restarts Agent Alarm while an alarm rings, with exact alarm access still on
 * (#119). The test runs outside the app's process so the app can be stopped under it.
 */
@RunWith(AndroidJUnit4::class)
class RestartWhileRingingTest {
  private val phone = Phone()

  @Before
  fun startFresh() {
    phone.startFresh()
    phone.allowExactAlarms()
    phone.allowNotifications()
  }

  /** Waits ten real minutes, like the ringing timeout in `RingingTest`. */
  @Test
  fun tenUnattendedMinutesCountFromTheFirstRingWhenTheAppRestartsMidRing() {
    val ringsAt = saveAlarm()
    phone.atTime(ringsAt - 3_000) {
      waitUntil("the alarm sound plays", 30_000) { phone.alarmSoundsPlaying() > 0 }
      val started = SystemClock.elapsedRealtime()

      SystemClock.sleep(180_000)
      val before = process()
      // Ends the app's process as a crash would. Android then restarts the ringing service and
      // repeats its latest request, as after any stop it did not ask for.
      phone.shell("am crash ${Phone.APP}")
      waitUntil("Android restarts Agent Alarm", 120_000) { process().let { it != null && it != before } }
      waitUntil("the alarm rings again", 60_000) { phone.alarmSoundsPlaying() > 0 }

      // Restarting the ten minutes would ring until about thirteen minutes after the first ring.
      waitUntil("the alarm sound stops", 720_000 - (SystemClock.elapsedRealtime() - started)) {
        phone.alarmSoundsPlaying() == 0
      }
      val rangFor = SystemClock.elapsedRealtime() - started
      assertTrue("Rang for only $rangFor ms", rangFor >= 595_000)
      assertTrue("Rang for $rangFor ms, so the restart started the ten minutes again", rangFor <= 660_000)
      waitUntil("the missed alarm notice", 30_000) { phone.hasNotification(MISSED) }
    }
  }

  /** The app's process ID, or null while it is not running. */
  private fun process(): String? = phone.shell("pidof ${Phone.APP}").trim().ifEmpty { null }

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
    const val MISSED = "Missed alarm"
  }
}
