package com.harshtandon.alarmmcp.ui

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which zone the clock shows after Android says the time or zone changed. */
class PhoneClockTest {
  private val stale = ZoneId.of("Etc/UTC")

  @Test
  fun aZoneChangeShowsTheNewZoneEvenWhileThisProcessStillReadsTheOldOne() {
    assertEquals(ZoneId.of("Etc/GMT+4"), zoneAfterChange("Etc/GMT+4", processZone = stale))
  }

  @Test
  fun aChangeThatNamesNoZoneShowsTheZoneThisProcessReads() {
    assertEquals(stale, zoneAfterChange(null, processZone = stale))
  }

  @Test
  fun aZoneNameThisPhoneDoesNotKnowFallsBackToTheZoneThisProcessReads() {
    assertEquals(stale, zoneAfterChange("Mars/Olympus_Mons", processZone = stale))
  }
}
