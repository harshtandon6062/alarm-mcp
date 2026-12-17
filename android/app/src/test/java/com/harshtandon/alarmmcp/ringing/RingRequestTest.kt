package com.harshtandon.alarmmcp.ringing

import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which alarm a ring request rings, including when Android repeats it after a restart. */
class RingRequestTest {
  private val now = Instant.parse("2026-12-17T07:00:00Z")
  private val due = Alarm("a", now.minusSeconds(30))

  @Test
  fun aFirstRequestRingsTheSavedAlarm() {
    assertEquals(due, alarmToRing(due, due.copy(label = "old"), redelivered = false, now))
  }

  @Test
  fun aFirstRequestStillRingsWhenTheAlarmIsNoLongerSaved() {
    assertEquals(due, alarmToRing(null, due, redelivered = false, now))
  }

  @Test
  fun aRepeatedRequestRingsAnAlarmThatIsStillDue() {
    assertEquals(due, alarmToRing(due, due, redelivered = true, now))
  }

  @Test
  fun aRepeatedRequestDoesNotRingAnAlarmThatHasEnded() {
    assertNull(alarmToRing(null, due, redelivered = true, now))
  }

  @Test
  fun aRepeatedRequestDoesNotRingAnAlarmSnoozedMeanwhile() {
    val snoozed = due.copy(snoozedUntil = now.plusSeconds(570))
    assertNull(alarmToRing(snoozed, due, redelivered = true, now))
  }
}
