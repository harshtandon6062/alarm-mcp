package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Turning alarms off and on, deleting them and undoing that, with a controlled clock and phone. */
class ControlTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "control").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val airport =
    Alarm("airport", now.plusSeconds(60), "Airport", requestId = "r1", createdBy = "g1")
  private val passport = Alarm("passport", now.plusSeconds(3_600), "Take passport", requestId = "r2")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android, keeps one broadcast for each alarm, which either rings or stays silent. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    val skips = mutableMapOf<String, Instant>()
    var scheduled = 0
    var allowed = true
    var refusal: Exception? = null

    override fun canScheduleExactAlarms() = allowed

    override fun schedule(alarm: Alarm) {
      refusal?.let { throw it }
      scheduled++
      skips.remove(alarm.id)
      rings[alarm.id] = alarm.nextRing
    }

    override fun scheduleSkip(alarm: Alarm) {
      cancel(alarm.id)
      refusal?.let { throw it }
      skips[alarm.id] = alarm.nextRing
    }

    override fun cancel(id: String) {
      rings.remove(id)
      skips.remove(id)
    }
  }

  private val phone = Phone()

  /** Opens only what was persisted, as after a restart. */
  private fun open() =
    Alarms(AlarmStore(directory), RecentStore(directory), phone, ReceiptStore(directory)) { now }

  private fun openWithBoth() = open().also { alarms ->
    listOf(airport, passport).forEach { alarms.answer(it) }
  }

  private fun Alarms.ids() = current.value.map { it.id }

  @Test
  fun turningAnAlarmOffStopsItsRingAndListsItLastWithItsDetails() {
    val alarms = openWithBoth()
    val before = checkNotNull(alarms.find(airport.id))
    now = now.plusSeconds(5)

    alarms.setEnabled(airport.id, false)

    assertEquals(mapOf(passport.id to passport.scheduledAt), phone.rings)
    val off = before.copy(
      enabled = false, revision = 2, lastModifiedBy = "user", lastModifiedAt = now,
    )
    assertEquals("The assistant still chose the time", "g1", off.lastTimeChangedBy)
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport.id, airport.id), opened.ids())
      assertEquals(off, opened.find(airport.id))
    }
    // A broadcast Android had already sent must stay silent too.
    assertNull(alarms.receive(airport.id))
  }

  @Test
  fun turningAnAlarmBackOnSchedulesItOnce() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    val scheduled = phone.scheduled

    val result = alarms.setEnabled(airport.id, true)
    alarms.setEnabled(airport.id, true)

    assertEquals(scheduled + 1, phone.scheduled)
    assertEquals(airport.scheduledAt, phone.rings[airport.id])
    assertEquals(emptyMap<String, Instant>(), phone.skips)
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(airport.id, passport.id), opened.ids())
      val on = checkNotNull(opened.find(airport.id))
      assertEquals(SaveResult.Saved(on), result)
      assertEquals(3, on.revision)
    }
    assertEquals(airport.id, alarms.receive(airport.id)?.id)
  }

  @Test
  fun anAlarmThatCannotBeScheduledStaysOffAndSaysWhy() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    val off = alarms.current.value

    fun assertStaysOff(expected: SaveResult) {
      assertEquals(expected, alarms.setEnabled(airport.id, true))
      assertEquals(off, alarms.current.value)
      assertEquals(off, open().current.value)
      assertNull(phone.rings[airport.id])
    }

    phone.refusal = IllegalStateException("Limit reached")
    assertStaysOff(SaveResult.SchedulingUnavailable)
    phone.refusal = SecurityException()
    assertStaysOff(SaveResult.ExactAlarmAccessRequired)
    phone.refusal = null
    phone.allowed = false
    assertStaysOff(SaveResult.ExactAlarmAccessRequired)
    assertEquals(false, alarms.canScheduleExactAlarms.value)
  }

  @Test
  fun anAlarmCanStillBeTurnedOffWhenAndroidRefusesTheSilentBroadcast() {
    val alarms = openWithBoth()
    phone.refusal = IllegalStateException("Limit reached")

    alarms.setEnabled(airport.id, false)

    assertNull(phone.rings[airport.id])
    assertEquals(false, alarms.find(airport.id)?.enabled)
  }

  @Test
  fun returnedAccessRestoresOnlyAlarmsThatAreOn() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    for (opened in listOf(alarms, open())) {
      phone.allowed = false
      phone.rings.clear()
      opened.refreshExactAlarmAccess()
      phone.allowed = true
      opened.refreshExactAlarmAccess()
      assertEquals(setOf(passport.id), phone.rings.keys)
      assertEquals(false, opened.find(airport.id)?.enabled)
    }
  }

  private fun skipped(alarm: Alarm) =
    RecentAlarm(alarm.id, alarm.scheduledAt, alarm.label, Outcome.Skipped, alarm.scheduledAt)

  @Test
  fun aDisabledAlarmMovesSilentlyToRecentAsSkippedAtItsTime() {
    val alarms = openWithBoth()
    val receipt = alarms.undelivered().first { it.alarmId == airport.id }
    alarms.setEnabled(airport.id, false)
    assertEquals(mapOf(airport.id to airport.scheduledAt), phone.skips)

    now = airport.scheduledAt.minusSeconds(1)
    assertNull(alarms.receive(airport.id))
    assertEquals(listOf(passport.id, airport.id), alarms.ids())

    // Android may deliver a silent broadcast a few minutes late.
    now = airport.scheduledAt.plusSeconds(300)
    assertNull("It must not ring", alarms.receive(airport.id))
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport.id), opened.ids())
      assertEquals(listOf(skipped(airport)), opened.recent.value)
      assertEquals("A repeat must not bring it back", receipt, opened.answer(airport))
      assertEquals(listOf(passport.id), opened.ids())
    }
  }

  @Test
  fun anAlarmCannotBeTurnedOnOrOffOnceItsTimeHasPassed() {
    val alarms = openWithBoth()
    alarms.setEnabled(passport.id, false)

    now = airport.scheduledAt
    assertEquals(SaveResult.NotInFuture, alarms.setEnabled(airport.id, false))
    assertEquals(airport.id, alarms.receive(airport.id)?.id)

    now = passport.scheduledAt
    phone.rings.clear()
    assertEquals(SaveResult.NotInFuture, alarms.setEnabled(passport.id, true))
    assertEquals(emptyMap<String, Instant>(), phone.rings)
    assertEquals(listOf(airport.id), alarms.ids())
    assertEquals(listOf(skipped(passport)), alarms.recent.value)
  }

  @Test
  fun openingTheAppSkipsDisabledAlarmsWhoseBroadcastWasLost() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    alarms.setEnabled(passport.id, false)

    now = airport.scheduledAt
    alarms.skipPassed()
    assertEquals(listOf(skipped(airport)), alarms.recent.value)

    now = passport.scheduledAt.plusSeconds(60)
    val restarted = open()
    assertEquals(emptyList<String>(), restarted.ids())
    assertEquals(listOf(skipped(passport), skipped(airport)), restarted.recent.value)
  }

  @Test
  fun turningASnoozedAlarmOffCancelsTheSnoozeRingUntilItIsTurnedOnAgain() {
    val alarms = openWithBoth()
    now = airport.scheduledAt
    alarms.receive(airport.id)
    alarms.snooze(setOf(airport.id))
    val snoozedUntil = now.plusSeconds(600)

    alarms.setEnabled(airport.id, false)
    assertNull(phone.rings[airport.id])
    assertEquals(snoozedUntil, open().find(airport.id)?.nextRing)

    now = now.plusSeconds(300)
    alarms.setEnabled(airport.id, true)
    assertEquals(snoozedUntil, phone.rings[airport.id])
    assertEquals(airport.scheduledAt, alarms.find(airport.id)?.scheduledAt)

    alarms.setEnabled(airport.id, false)
    now = snoozedUntil
    assertNull(alarms.receive(airport.id))
    assertEquals(
      listOf(skipped(airport).copy(endedAt = snoozedUntil)),
      alarms.recent.value,
    )
  }

  @Test
  fun editingADisabledAlarmKeepsItOffAndSilent() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    // Nothing is scheduled, so this needs no exact alarm access.
    phone.allowed = false
    val later = airport.scheduledAt.plusSeconds(7_200)

    val result = alarms.edit(airport.id, later, "Station")

    assertEquals(mapOf(airport.id to later), phone.skips)
    assertNull(phone.rings[airport.id])
    for (opened in listOf(alarms, open())) {
      val edited = checkNotNull(opened.find(airport.id))
      assertEquals(SaveResult.Saved(edited), result)
      assertEquals(false, edited.enabled)
      assertEquals(listOf(later, "Station"), listOf(edited.scheduledAt, edited.label))
      assertEquals(listOf("g1", "r1"), listOf(edited.createdBy, edited.requestId))
      assertEquals(3, edited.revision)
    }
    now = airport.scheduledAt
    assertNull(alarms.receive(airport.id))
    assertEquals(listOf(passport.id, airport.id), alarms.ids())
  }

  @Test
  fun aDeletedAlarmDoesNotRingOrReturnWhenItsRequestIsRepeated() {
    val alarms = openWithBoth()
    val receipt = alarms.undelivered().first { it.alarmId == airport.id }

    alarms.delete(airport.id)

    assertEquals(setOf(passport.id), phone.rings.keys)
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport.id), opened.ids())
      assertEquals(receipt, opened.answer(airport))
      assertNull(opened.receive(airport.id))
      assertEquals(listOf(passport.id), opened.ids())
      assertEquals(emptyList<RecentAlarm>(), opened.recent.value)
    }
    assertEquals(setOf(passport.id), phone.rings.keys)
  }

  @Test
  fun undoRestoresADeletedAlarmItsDetailsAndItsRing() {
    val alarms = openWithBoth()
    val before = checkNotNull(alarms.find(airport.id))
    val receipts = alarms.undelivered()
    alarms.delete(airport.id)
    assertEquals(airport.id, alarms.deleted.value?.id)

    now = now.plusSeconds(5)
    val result = alarms.undoDelete()
    assertNull(alarms.undoDelete())

    // Deleting and undoing are two changes, so an assistant that read either revision is out of date.
    val restored = before.copy(revision = 3, lastModifiedBy = "user", lastModifiedAt = now)
    assertEquals(SaveResult.Saved(restored), result)
    assertEquals(airport.scheduledAt, phone.rings[airport.id])
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(airport.id, passport.id), opened.ids())
      assertEquals(restored, opened.find(airport.id))
      assertEquals(receipts.toSet(), opened.undelivered().toSet())
      assertNull(opened.deleted.value)
    }
  }

  @Test
  fun undoAfterTheTimeHasPassedNeverRingsLate() {
    val alarms = openWithBoth()
    alarms.delete(airport.id)
    phone.rings.clear()
    now = airport.scheduledAt

    assertEquals(SaveResult.NotInFuture, alarms.undoDelete())

    assertEquals(emptyMap<String, Instant>(), phone.rings)
    assertEquals(listOf(passport.id), alarms.ids())
    assertEquals(emptyList<RecentAlarm>(), alarms.recent.value)
  }

  @Test
  fun undoPutsADisabledAlarmBackOffOrInRecentOnceItsTimeHasPassed() {
    val alarms = openWithBoth()
    alarms.setEnabled(airport.id, false)
    // Nothing is scheduled, so this needs no exact alarm access.
    phone.allowed = false
    alarms.delete(airport.id)
    assertEquals(emptyMap<String, Instant>(), phone.skips)

    alarms.undoDelete()
    assertEquals(false, alarms.find(airport.id)?.enabled)
    assertEquals(mapOf(airport.id to airport.scheduledAt), phone.skips)
    assertNull(phone.rings[airport.id])

    alarms.delete(airport.id)
    now = airport.scheduledAt
    assertEquals(SaveResult.NotInFuture, alarms.undoDelete())
    assertEquals(listOf(passport.id), alarms.ids())
    assertEquals(listOf(skipped(airport)), alarms.recent.value)
  }

  @Test
  fun undoRestoresASnoozeThatIsStillAhead() {
    val alarms = openWithBoth()
    now = airport.scheduledAt
    alarms.snooze(setOf(airport.id))
    alarms.delete(airport.id)

    now = now.plusSeconds(5)
    alarms.undoDelete()

    assertEquals(airport.scheduledAt.plusSeconds(600), phone.rings[airport.id])
    assertEquals(airport.scheduledAt, alarms.find(airport.id)?.scheduledAt)
  }

  /** Without access no alarm can ring, which the banner above the list says. */
  @Test
  fun undoWithoutAccessRestoresAnAlarmThatRingsOnceAccessReturns() {
    val alarms = openWithBoth()
    phone.allowed = false
    phone.rings.clear()
    alarms.refreshExactAlarmAccess()
    alarms.delete(airport.id)

    assertEquals(SaveResult.ExactAlarmAccessRequired, alarms.undoDelete())
    assertEquals(true, alarms.find(airport.id)?.enabled)
    assertEquals(false, alarms.canScheduleExactAlarms.value)

    phone.allowed = true
    alarms.refreshExactAlarmAccess()
    assertEquals(setOf(airport.id, passport.id), phone.rings.keys)
  }

  @Test
  fun undoThatAndroidRefusesBringsTheAlarmBackOff() {
    val alarms = openWithBoth()
    alarms.delete(airport.id)
    phone.refusal = IllegalStateException("Limit reached")

    assertEquals(SaveResult.SchedulingUnavailable, alarms.undoDelete())

    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport.id, airport.id), opened.ids())
      assertEquals(false, opened.find(airport.id)?.enabled)
    }
  }

  @Test
  fun undoIsOfferedOnlyForTheLastDeletionAndOnlyBriefly() {
    val alarms = openWithBoth()
    alarms.delete(airport.id)
    val first = checkNotNull(alarms.deleted.value)
    alarms.delete(passport.id)
    // The first offer ends after the second one has replaced it.
    alarms.forgetDeleted(first)
    assertEquals(passport.id, alarms.deleted.value?.id)

    alarms.forgetDeleted(checkNotNull(alarms.deleted.value))
    assertNull(alarms.undoDelete())
    assertEquals(emptyList<String>(), alarms.ids())
  }
}
