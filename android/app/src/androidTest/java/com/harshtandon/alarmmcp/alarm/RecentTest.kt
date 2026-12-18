package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** How long ended alarms stay in Recent, with a controlled clock and phone. */
class RecentTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "recent").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Accepts every alarm. These tests only end alarms. */
  private object Phone : AlarmScheduler {
    override fun canScheduleExactAlarms() = true

    override fun schedule(alarm: Alarm) = Unit

    override fun scheduleSkip(alarm: Alarm) = Unit

    override fun cancel(id: String) = Unit
  }

  /** Opens only what was persisted, as after a restart. */
  private fun open() =
    Alarms(AlarmStore(directory), RecentStore(directory), Phone, ReceiptStore(directory)) { now }

  /** Saves an alarm a minute ahead and lets that minute pass. */
  private fun Alarms.due(label: String): Alarm {
    val saved = save(now.plusSeconds(60), label) as SaveResult.Saved
    now = now.plusSeconds(60)
    return saved.alarm
  }

  private fun recent(alarm: Alarm, outcome: Outcome) =
    RecentAlarm(alarm.id, alarm.scheduledAt, alarm.label, outcome, alarm.scheduledAt)

  @Test
  fun anEndedAlarmLeavesRecentSevenDaysLaterEvenWhenNothingElseEnds() {
    val alarms = open()
    val airport = alarms.due("Airport")
    alarms.dismiss(setOf(airport.id))
    now = now.plus(Duration.ofHours(1))
    val station = alarms.due("Station")
    alarms.miss(setOf(station.id))
    val both = listOf(recent(station, Outcome.Missed), recent(airport, Outcome.Completed))
    assertEquals(both, alarms.recent.value)

    // One second short of seven days, Airport is still recent.
    now = airport.scheduledAt.plus(SEVEN_DAYS).minusSeconds(1)
    alarms.dropExpiredRecent()
    assertEquals(both, alarms.recent.value)
    assertEquals(both, open().recent.value)

    // Seven days after Airport ended, only Station is left, in the open app and after a restart.
    now = airport.scheduledAt.plus(SEVEN_DAYS)
    alarms.dropExpiredRecent()
    assertEquals(listOf(recent(station, Outcome.Missed)), alarms.recent.value)
    assertEquals(listOf(recent(station, Outcome.Missed)), open().recent.value)
  }

  @Test
  fun openingTheAppAfterAWeekShowsNoOldRecentAlarms() {
    val alarms = open()
    val airport = alarms.due("Airport")
    alarms.dismiss(setOf(airport.id))

    now = airport.scheduledAt.plus(SEVEN_DAYS).plusSeconds(1)

    assertEquals(emptyList<RecentAlarm>(), open().recent.value)
  }

  @Test
  fun aSkippedAlarmCountsItsSevenDaysFromItsTime() {
    val alarms = open()
    val dentist = (alarms.save(now.plusSeconds(60), "Dentist") as SaveResult.Saved).alarm
    alarms.setEnabled(dentist.id, false)
    // The app notices the skip a day late, for example because the phone was off.
    now = dentist.scheduledAt.plus(Duration.ofDays(1))
    alarms.skipPassed()
    assertEquals(listOf(recent(dentist, Outcome.Skipped)), alarms.recent.value)

    now = dentist.scheduledAt.plus(SEVEN_DAYS)
    alarms.dropExpiredRecent()

    assertEquals(emptyList<RecentAlarm>(), alarms.recent.value)
  }

  private companion object {
    val SEVEN_DAYS: Duration = Duration.ofDays(7)
  }
}
