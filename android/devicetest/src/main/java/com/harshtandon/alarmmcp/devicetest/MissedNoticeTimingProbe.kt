package com.harshtandon.alarmmcp.devicetest

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Probe for the RC1 phone finding (missed notice only after exact access came back). Not for
 * integration. Unlike ExactAlarmAccessTest, the clock moves only to just before the alarm and the
 * rest is real time, so Android's own window decides when the silent checks arrive. The runner
 * prints only source lines, never messages, so each outcome fails on a line of its own: read the
 * result from the line number in the log.
 */
@RunWith(AndroidJUnit4::class)
class MissedNoticeTimingProbe {
  private val phone = Phone()

  @Before
  fun startFresh() {
    phone.startFresh()
    phone.allowExactAlarms()
    phone.allowNotifications()
  }

  @Test
  fun tenUnattendedMinutesWithoutAccessInRealTime() {
    val ringsAt = saveAlarm()
    phone.denyExactAlarms()
    phone.device.pressHome()
    phone.atTime(ringsAt - LEAD) {
      checkCount()
      outcome(waitForNotice(ringsAt + WAIT)?.minus(ringsAt))
    }
  }

  @Test
  fun tenUnattendedMinutesWithoutAccessWhileBackgroundRestricted() {
    val ringsAt = saveAlarm()
    // What Android's "Restricted" battery setting sets.
    phone.shell("appops set ${Phone.APP} RUN_ANY_IN_BACKGROUND ignore")
    try {
      phone.denyExactAlarms()
      phone.device.pressHome()
      phone.atTime(ringsAt - LEAD) {
        checkCount()
        val seenAt = waitForNotice(ringsAt + WAIT)
        if (seenAt != null) outcome(seenAt - ringsAt)
        phone.allowExactAlarms()
        val restoredAt = System.currentTimeMillis()
        if (waitForNotice(restoredAt + 45_000) != null) fail("not seen in window; seen within 45 s of restoring access")
        fail("not seen in window, nor within 45 s of restoring access")
      }
    } finally {
      phone.shell("appops set ${Phone.APP} RUN_ANY_IN_BACKGROUND allow")
    }
  }

  /** Polls Android's notification list; returns when the missed notice was first seen, or null. */
  private fun waitForNotice(until: Long): Long? {
    while (System.currentTimeMillis() < until) {
      if (phone.hasNotification(MISSED)) return System.currentTimeMillis()
      SystemClock.sleep(5_000)
    }
    return null
  }

  /** Fails only if Android did not keep both silent checks after access was withdrawn. */
  private fun checkCount() {
    val lines = phone.shell("dumpsys alarm").lines()
    val checks = lines.indices.count { i ->
      "Alarm{" in lines[i] && Phone.APP in lines[i] &&
        lines.subList(i, minOf(i + 4, lines.size)).any { "DueCheckReceiver" in it || "check/" in it }
    }
    when {
      checks == 0 -> fail("no silent checks left after withdrawal")
      checks == 1 -> fail("one silent check left after withdrawal")
    }
  }

  /** One line per outcome, because the log keeps only line numbers. */
  private fun outcome(afterDue: Long?) {
    when {
      afterDue == null -> fail("not seen within the window")
      afterDue < 0 -> fail("seen before due")
      afterDue <= 30_000 -> fail("seen within 30 s of due")
      afterDue <= 120_000 -> fail("seen within 2 min of due")
      afterDue <= 300_000 -> fail("seen within 5 min of due")
      afterDue <= 540_000 -> fail("seen within 9 min of due")
      afterDue <= 620_000 -> fail("seen within 10 min 20 s of due")
      else -> fail("seen later")
    }
  }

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
    const val LEAD = 30_000L
    const val WAIT = 620_000L
  }
}
