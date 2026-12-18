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
  private var exactAlarmsAllowed = true
  private val airport = Alarm("airport", now.plusSeconds(1), "Airport", requestId = "r1")
  private val passport = Alarm("passport", now.plusSeconds(1), "Take passport", requestId = "r2")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Opens only what was persisted, as after a restart. */
  private fun open(register: (Alarm) -> Unit): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = exactAlarmsAllowed
      override fun schedule(alarm: Alarm) = register(alarm)
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) = Unit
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

  /**
   * Android may stop the app the moment it accepts the snooze, as when exact alarm access is
   * withdrawn. The app must still know the alarm is snoozed, or it shows a passed alarm while
   * Android holds a later ring, and cannot restore that ring when access returns.
   */
  @Test
  fun aSnoozeIsKeptWhenTheAppStopsAsAndroidAcceptsIt() {
    class ProcessStopped : Error()
    val alarms = open { if (it.snoozedUntil != null) throw ProcessStopped() }
    alarms.answer(airport)
    now = airport.scheduledAt
    alarms.receive(airport.id)
    try {
      alarms.snooze(setOf(airport.id))
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Android now holds the snoozed ring.
    }

    val restarted = open {}
    assertEquals(now.plusSeconds(600), restarted.find(airport.id)?.nextRing)
  }

  /** The app can also stop before Android takes the snooze, so the next start gives it again, once. */
  @Test
  fun aSnoozeInterruptedBeforeAndroidTookItIsRegisteredOnRestart() {
    class ProcessStopped : Error()
    val alarms = open { if (it.snoozedUntil != null) throw ProcessStopped() }
    alarms.answer(airport)
    now = airport.scheduledAt
    alarms.receive(airport.id)
    try {
      alarms.snooze(setOf(airport.id))
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Android may not hold the snoozed ring.
    }

    val registered = mutableListOf<Instant>()
    open { registered += it.nextRing }
    assertEquals(listOf(now.plusSeconds(600)), registered)
    open { fail("Android already holds the snooze") }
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

  /** Exact alarm access is withdrawn, which drops every ring, then allowed and noticed twice. */
  private fun Alarms.loseAndRegainAccess(whileWithdrawn: () -> Unit = {}) {
    exactAlarmsAllowed = false
    refreshExactAlarmAccess()
    whileWithdrawn()
    exactAlarmsAllowed = true
    // The grant broadcast and the resumed app each refresh.
    refreshExactAlarmAccess()
    refreshExactAlarmAccess()
  }

  private fun snoozeBoth() {
    val alarms = open {}
    listOf(airport, passport).forEach { alarms.answer(it) }
    now = airport.scheduledAt
    alarms.snooze(setOf(airport.id, passport.id))
  }

  @Test
  fun returnedAccessRestoresASnoozedAlarmOnceAtItsSnoozedTime() {
    open {}.answer(airport)
    now = airport.scheduledAt
    val registered = mutableListOf<Instant>()
    val alarms = open { registered += it.nextRing }
    alarms.receive(airport.id)
    alarms.snooze(setOf(airport.id))
    val snoozedUntil = now.plusSeconds(600)
    alarms.refreshExactAlarmAccess()
    assertEquals("Reopening the app must not repeat the snooze", listOf(snoozedUntil), registered)

    registered.clear()
    alarms.loseAndRegainAccess { now = now.plusSeconds(300) }
    assertEquals(listOf(snoozedUntil), registered)

    // Android usually stops the app when access is withdrawn.
    registered.clear()
    val restarted = open { registered += it.nextRing }
    restarted.refreshExactAlarmAccess()
    restarted.refreshExactAlarmAccess()
    assertEquals(listOf(snoozedUntil), registered)
    assertEquals(airport.scheduledAt, restarted.find(airport.id)?.scheduledAt)
  }

  /** An assistant's request that expects the current revision must stay valid after a snooze. */
  @Test
  fun snoozingAndRestoringAreNotChangesToTheAlarm() {
    val alarms = open {}
    alarms.answer(airport.copy(createdBy = "g1"))
    alarms.edit(airport.id, airport.scheduledAt, "Station")
    val before = checkNotNull(alarms.find(airport.id))
    now = airport.scheduledAt
    alarms.receive(airport.id)
    alarms.snooze(setOf(airport.id))
    val snoozed = before.copy(snoozedUntil = now.plusSeconds(600))
    assertEquals(snoozed, alarms.find(airport.id))

    alarms.loseAndRegainAccess { now = now.plusSeconds(60) }
    assertEquals(snoozed, alarms.find(airport.id))
    val restarted = open {}
    restarted.refreshExactAlarmAccess()
    assertEquals(snoozed, restarted.find(airport.id))
  }

  @Test
  fun oneFailedRestoreDoesNotStopOtherSnoozedAlarms() {
    snoozeBoth()
    var failing = true
    val registered = mutableListOf<String>()
    val alarms = open {
      if (failing && it.id == airport.id) throw IllegalStateException("Limit reached")
      registered += it.id
    }
    alarms.loseAndRegainAccess()
    assertEquals(listOf(passport.id), registered)

    failing = false
    alarms.refreshExactAlarmAccess()
    assertEquals(listOf(passport.id, airport.id), registered)
  }

  @Test
  fun alarmsThatCameDueWithoutAccessAreNotRestoredLate() {
    snoozeBoth()
    val due = Alarm("due", now.plusSeconds(600), requestId = "r3")
    val later = Alarm("later", now.plusSeconds(900), requestId = "r4")
    val registered = mutableListOf<String>()
    val alarms = open { registered += it.id }
    listOf(due, later).forEach { alarms.answer(it) }
    registered.clear()

    alarms.loseAndRegainAccess { now = due.scheduledAt }
    assertEquals(listOf(later.id), registered)

    registered.clear()
    open { registered += it.id }.refreshExactAlarmAccess()
    assertEquals(listOf(later.id), registered)
  }
}
