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
 * rest is real time, so Android's own window decides when the silent checks arrive. Each case
 * always fails with what it measured, so the runner prints it.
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
      val checks = appAlarms()
      val seenAt = waitForNotice(ringsAt + WAIT)
      fail(report("default battery", ringsAt, seenAt, null, checks))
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
        val checks = appAlarms()
        val seenAt = waitForNotice(ringsAt + WAIT)
        var afterRestore: Long? = null
        if (seenAt == null) {
          phone.allowExactAlarms()
          val restoredAt = System.currentTimeMillis()
          afterRestore = waitForNotice(restoredAt + 45_000)?.let { it - restoredAt }
        }
        fail(report("background restricted", ringsAt, seenAt, afterRestore, checks))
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

  private fun appAlarms(): String {
    val lines = phone.shell("dumpsys alarm").lines()
    return lines.indices
      .filter { "Alarm{" in lines[it] && Phone.APP in lines[it] }
      .joinToString(" | ") { i -> lines.subList(i, minOf(i + 3, lines.size)).joinToString(" ") { it.trim() } }
      .take(1_500)
  }

  private fun report(case: String, ringsAt: Long, seenAt: Long?, afterRestore: Long?, checks: String) =
    "PROBE [$case] notice ${seenAt?.let { "${(it - ringsAt) / 1000} s after due" } ?: "NOT seen by ${WAIT / 1000} s after due"}" +
      (afterRestore?.let { "; after restoring access: $it ms" } ?: "") +
      "; bucket=${phone.shell("am get-standby-bucket ${Phone.APP}").trim()}" +
      "; pending app alarms after withdrawal: $checks"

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
