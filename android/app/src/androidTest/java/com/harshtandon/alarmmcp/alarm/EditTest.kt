package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Editing alarms that are snoozed or that Android will not register again. */
class EditTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "edit").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val airport =
    Alarm("airport", now.plusSeconds(1), "Airport", requestId = "r1", createdBy = "g1")
  private val passport = Alarm("passport", now.plusSeconds(3_600), "Take passport", requestId = "r2")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android, keeps the last ring it accepted for each alarm when it refuses another. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    var allowed = true
    var refusal: Exception? = null

    override fun canScheduleExactAlarms() = allowed

    override fun schedule(alarm: Alarm) {
      refusal?.let { throw it }
      rings[alarm.id] = alarm.nextRing
    }
    override fun scheduleSkip(alarm: Alarm) = Unit
    override fun cancel(id: String) = Unit
  }

  private val phone = Phone()

  /** Opens only what was persisted, as after a restart. */
  private fun open() =
    Alarms(AlarmStore(directory), RecentStore(directory), phone, ReceiptStore(directory)) { now }

  @Test
  fun editingEndsTheSnoozeAndKeepsTheRequestThatCreatedTheAlarm() {
    val alarms = open()
    val receipts = listOf(airport, passport).map { checkNotNull(alarms.answer(it)) }
    now = airport.scheduledAt
    alarms.snooze(setOf(airport.id))
    val later = now.plusSeconds(7_200)

    alarms.edit(airport.id, later, "Station")

    assertEquals(later, phone.rings[airport.id])
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport.id, airport.id), opened.current.value.map { it.id })
      val edited = checkNotNull(opened.find(airport.id))
      assertEquals(later, edited.nextRing)
      assertNull(edited.snoozedUntil)
      assertEquals("Station", edited.label)
      assertEquals("g1", edited.createdBy)
      assertEquals(receipts.toSet(), opened.undelivered().toSet())
      assertEquals(receipts.first(), opened.answer(airport))
    }
    assertEquals("A repeated request moved the alarm", later, phone.rings[airport.id])
  }

  @Test
  fun editingRaisesTheRevisionAndRecordsWhoChangedWhat() {
    val alarms = open()
    alarms.answer(airport)
    val created = checkNotNull(alarms.find(airport.id))
    assertEquals(now, created.lastModifiedAt)

    now = now.plusMillis(500)
    alarms.edit(airport.id, airport.scheduledAt, "Station")
    val renamed = created.copy(
      label = "Station", revision = 2, lastModifiedBy = "user", lastModifiedAt = now,
    )
    assertEquals("The assistant still chose the time", "g1", renamed.lastTimeChangedBy)
    for (opened in listOf(alarms, open())) assertEquals(renamed, opened.find(airport.id))

    val later = now.plusSeconds(7_200)
    alarms.edit(airport.id, later, "Station")
    val moved = renamed.copy(scheduledAt = later, revision = 3, lastTimeChangedBy = "user")
    for (opened in listOf(alarms, open())) assertEquals(moved, opened.find(airport.id))
  }

  @Test
  fun anEditAndroidRefusesLeavesTheAlarmAndItsSnoozeAsTheyWere() {
    val alarms = open()
    listOf(airport, passport).forEach { alarms.answer(it) }
    now = airport.scheduledAt
    alarms.snooze(setOf(airport.id))
    val before = alarms.current.value
    val rings = phone.rings.toMap()

    fun assertEditFails(expected: SaveResult) {
      for (id in listOf(airport.id, passport.id)) {
        assertEquals(expected, alarms.edit(id, now.plusSeconds(7_200), "Changed"))
      }
      assertEquals(rings, phone.rings)
      assertEquals(before, alarms.current.value)
      assertEquals(before, open().current.value)
    }

    phone.refusal = SecurityException()
    assertEditFails(SaveResult.ExactAlarmAccessRequired)
    phone.refusal = IllegalStateException("Limit reached")
    assertEditFails(SaveResult.SchedulingUnavailable)
    phone.refusal = null
    phone.allowed = false
    assertEditFails(SaveResult.ExactAlarmAccessRequired)

    now = before.first().nextRing
    assertEquals("Airport", alarms.receive(airport.id)?.label)
  }

  /** Android drops every ring when the person withdraws exact alarm access. */
  @Test
  fun anEditWithoutAccessReportsItAndReturnedAccessRestoresTheUnchangedAlarm() {
    val alarms = open()
    alarms.answer(passport)
    alarms.refreshExactAlarmAccess()
    phone.allowed = false
    phone.rings.clear()

    val changed = now.plusSeconds(7_200)
    assertEquals(
      SaveResult.ExactAlarmAccessRequired,
      alarms.edit(passport.id, changed, "Changed"),
    )
    assertEquals(false, alarms.canScheduleExactAlarms.value)

    phone.allowed = true
    alarms.refreshExactAlarmAccess()
    assertEquals(mapOf(passport.id to passport.scheduledAt), phone.rings)

    assertTrue(alarms.edit(passport.id, changed, "Changed") is SaveResult.Saved)
    assertEquals(mapOf(passport.id to changed), phone.rings)
  }

  /** The editor offers a snoozed alarm's next ring, so saving that time leaves it alone. */
  @Test
  fun renamingASnoozedAlarmKeepsItsTimeItsSnoozeAndWhoChoseTheTime() {
    val alarms = open()
    alarms.answer(airport)
    now = airport.scheduledAt
    alarms.snooze(setOf(airport.id))
    val snoozed = checkNotNull(alarms.find(airport.id))

    alarms.edit(airport.id, snoozed.nextRing, "Station")

    val renamed = snoozed.copy(
      label = "Station", revision = 2, lastModifiedBy = "user", lastModifiedAt = now,
    )
    assertEquals("g1", renamed.lastTimeChangedBy)
    for (opened in listOf(alarms, open())) assertEquals(renamed, opened.find(airport.id))
    assertEquals(now.plusSeconds(600), phone.rings[airport.id])
  }
}
