package com.harshtandon.alarmmcp.ringing

import org.junit.Assert.assertEquals
import org.junit.Test

/** When a ringing alarm is reported missed, counted from when it started ringing (#119). */
class UnattendedTimeoutTest {
  private val minute = 60_000L
  private val firstRing = RingStart(boot = 3, elapsedMillis = 100 * minute)

  @Test
  fun aFirstRingGetsTheFullTenMinutes() {
    val start = ringStart(saved = null, now = firstRing, redelivered = false)
    assertEquals(10 * minute, millisUntilMissed(start, now = firstRing))
  }

  @Test
  fun anAlarmThatRingsAgainAfterTheAppRestartsKeepsItsFirstStart() {
    val restarted = firstRing.copy(elapsedMillis = firstRing.elapsedMillis + 3 * minute)
    val start = ringStart(saved = firstRing, now = restarted, redelivered = true)
    assertEquals(firstRing, start)
    assertEquals(7 * minute, millisUntilMissed(start, now = restarted))
  }

  @Test
  fun aRestartAfterTheTenMinutesReportsTheAlarmMissedAtOnce() {
    val late = firstRing.copy(elapsedMillis = firstRing.elapsedMillis + 12 * minute)
    val start = ringStart(saved = firstRing, now = late, redelivered = true)
    assertEquals(0L, millisUntilMissed(start, now = late))
  }

  @Test
  fun aNewRingStartsTheTenMinutesAgainEvenIfTheAlarmRangBefore() {
    // A snoozed alarm rings again with the same ID.
    val again = firstRing.copy(elapsedMillis = firstRing.elapsedMillis + 20 * minute)
    assertEquals(again, ringStart(saved = firstRing, now = again, redelivered = false))
  }

  @Test
  fun aStartFromBeforeThePhoneRestartedIsNotUsed() {
    val afterBoot = RingStart(boot = 4, elapsedMillis = 200 * minute)
    assertEquals(afterBoot, ringStart(saved = firstRing, now = afterBoot, redelivered = true))
  }

  @Test
  fun aRepeatedRequestWithNoSavedStartGetsTheFullTenMinutes() {
    assertEquals(firstRing, ringStart(saved = null, now = firstRing, redelivered = true))
  }
}
