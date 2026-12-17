package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Snoozing alarms whose registration with Android can fail or be interrupted. */
class SnoozeTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "snooze").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val airport = Alarm("airport", now.plusSeconds(1), "Airport", requestId = "r1")
  private val passport = Alarm("passport", now.plusSeconds(1), "Take passport", requestId = "r2")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Opens only what was persisted, as after a restart. */
  private fun open(register: (Alarm) -> Unit): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) = register(alarm)
    }
    return Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      scheduler,
      ReceiptStore(directory),
    ) { now }
  }

  @Test
  fun aSnoozeSurvivesARestartAndStillRings() {
    val alarms = open {}
    val receipt = checkNotNull(alarms.answer(airport))
    val between = checkNotNull(alarms.answer(passport.copy(scheduledAt = now.plusSeconds(60))))
    now = airport.scheduledAt
    alarms.receive(airport.id)
    alarms.snooze(setOf(airport.id))

    val restarted = open { fail("Android already holds both alarms") }
    assertEquals(listOf("passport", "airport"), restarted.current.value.map { it.id })
    assertEquals(now.plusSeconds(600), restarted.find(airport.id)?.nextRing)
    assertEquals(airport.scheduledAt, restarted.find(airport.id)?.scheduledAt)
    assertEquals(receipt, restarted.answer(airport))
    assertEquals(setOf(receipt, between), restarted.undelivered().toSet())

    now = now.plusSeconds(600)
    assertEquals(airport.id, restarted.receive(airport.id)?.id)
  }

  @Test
  fun anAlarmDeliveredAfterAnInterruptedRegistrationCanBeSnoozed() {
    class ProcessStopped : Error()
    try {
      open { throw ProcessStopped() }.answer(airport)
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Android may hold the alarm although the app never recorded it.
    }
    now = airport.scheduledAt
    val registered = mutableListOf<Instant>()
    val restarted = open { registered += it.nextRing }
    restarted.receive(airport.id)
    val receipt = restarted.undelivered().single()
    restarted.snooze(setOf(airport.id))
    assertEquals(listOf(now.plusSeconds(600)), registered)

    val again = open { fail("A snoozed alarm is not an interrupted registration") }
    assertEquals(now.plusSeconds(600), again.current.value.single().nextRing)
    assertEquals(receipt, again.undelivered().single())
  }

  @Test
  fun oneFailedSnoozeDoesNotStopTheOthers() {
    val alarms = open {
      if (it.id == airport.id && it.snoozedUntil != null) throw IllegalStateException("Limit reached")
    }
    val receipts = listOf(airport, passport).map { checkNotNull(alarms.answer(it)) }
    now = airport.scheduledAt
    assertEquals(setOf(passport.id), alarms.snooze(setOf(airport.id, passport.id)))

    for (opened in listOf(alarms, open { fail("Nothing is being registered") })) {
      assertNull("A failed snooze must not promise a ring", opened.find(airport.id)?.snoozedUntil)
      assertEquals(now.plusSeconds(600), opened.find(passport.id)?.nextRing)
      assertTrue(opened.recent.value.isEmpty())
      assertEquals(receipts.toSet(), opened.undelivered().toSet())
    }
  }
}
