package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.delivery.updateAcknowledgement
import com.harshtandon.alarmmcp.delivery.updateRequest
import java.nio.file.Files
import java.time.Instant
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An assistant's change to a current alarm, checked against the phone's own revision (#15). */
class UpdateTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "update").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val seven = now.plusSeconds(7 * 3_600)
  private val eight = seven.plusSeconds(3_600)
  private val six = seven.minusSeconds(3_600)

  private val airport = Alarm(
    id = "a1",
    scheduledAt = seven,
    label = "Airport",
    requestId = "r1",
    createdBy = "g1",
    externalSource = "calendar:personal",
    externalId = "event7",
    referenceTime = seven.plusSeconds(1_800),
    offsetMinutes = 30,
    metadata = """{"terminal":2}""",
  )

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android, keeps the last ring and silent skip it accepted for each alarm. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    val skips = mutableMapOf<String, Instant>()
    var allowed = true

    override fun canScheduleExactAlarms() = allowed

    override fun schedule(alarm: Alarm) {
      if (!allowed) throw SecurityException()
      skips.remove(alarm.id)
      rings[alarm.id] = alarm.nextRing
    }

    override fun scheduleSkip(alarm: Alarm) {
      rings.remove(alarm.id)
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
    Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      phone,
      ReceiptStore(directory),
      updateStore = UpdateStore(directory),
    ) { now }

  private fun request(
    id: String,
    expectedRevision: Int,
    changes: AlarmChanges,
    deadline: Instant = minOf(seven, changes.scheduledAt ?: seven),
    grant: String = "g2",
    sequence: Int = 2,
  ) = UpdateRequest(id, airport.id, grant, sequence, expectedRevision, deadline, changes)

  private val taxi = AlarmChanges(label = Change("Taxi"))

  @Test
  fun aStaleRenameAfterTheOwnerTurnedTheAlarmOffChangesNothing() {
    val alarms = open()
    alarms.answer(airport)
    alarms.setEnabled(airport.id, false)
    val off = alarms.current.value

    val conflict = checkNotNull(alarms.update(request("r2", 1, taxi)))
    assertEquals(UpdateAnswer.Status.Conflict, conflict.status)
    assertEquals(2, conflict.revision)
    assertEquals(off, alarms.current.value)
    val sent = updateAcknowledgement(conflict)
    assertEquals("update_alarm", sent.getString("operation"))
    assertEquals(2, sent.getInt("sequence"))
    assertEquals("conflict", sent.getString("status"))
    assertEquals("stale_revision", sent.getString("code"))
    assertEquals(2, sent.getInt("current_revision"))

    // A fresh rename with the current revision keeps the alarm off and its time's author.
    now = now.plusSeconds(60)
    val applied = checkNotNull(alarms.update(request("r3", 2, taxi)))
    assertEquals(UpdateAnswer.Status.Applied, applied.status)
    assertEquals(3, applied.revision)
    assertEquals(now, applied.appliedAt)
    val renamed = checkNotNull(alarms.find(airport.id))
    assertEquals(
      off.single().copy(label = "Taxi", revision = 3, lastModifiedBy = "g2", lastModifiedAt = now),
      renamed,
    )
    assertFalse(renamed.enabled)
    assertEquals("g1", renamed.lastTimeChangedBy)
    assertFalse("A rename made the disabled alarm ring", airport.id in phone.rings)
    val confirmed = updateAcknowledgement(applied)
    assertEquals("applied", confirmed.getString("status"))
    assertEquals(3, confirmed.getInt("revision"))
    assertEquals(now.toString(), confirmed.getString("applied_at"))

    // Each request keeps its first answer, even after a restart and later changes.
    alarms.setEnabled(airport.id, true)
    val reopened = open()
    assertEquals(conflict, reopened.update(request("r2", 1, taxi)))
    assertEquals(applied, reopened.update(request("r3", 2, taxi)))
    assertEquals(setOf(conflict, applied), reopened.undeliveredUpdates().toSet())
    assertEquals("Taxi", reopened.find(airport.id)?.label)
    assertEquals(4, reopened.find(airport.id)?.revision)
    reopened.markDelivered(conflict)
    assertEquals(listOf(applied), open().undeliveredUpdates())
  }

  @Test
  fun aMoveEndsTheSnoozeRecordsTheAssistantAndRegistersTheNewRing() {
    val alarms = open()
    alarms.answer(airport)
    now = seven
    alarms.snooze(setOf(airport.id))
    val snoozed = checkNotNull(alarms.find(airport.id))
    now = now.plusSeconds(60)

    // A rename leaves the snooze alone.
    val renamed = alarms.update(request("r2", 1, taxi, deadline = snoozed.nextRing))
    assertEquals(UpdateAnswer.Status.Applied, renamed?.status)
    assertEquals(snoozed.snoozedUntil, alarms.find(airport.id)?.snoozedUntil)
    assertEquals(snoozed.nextRing, phone.rings[airport.id])

    val moved = alarms.update(
      request("r3", 2, AlarmChanges(scheduledAt = eight), deadline = snoozed.nextRing, sequence = 3)
    )
    assertEquals(UpdateAnswer.Status.Applied, moved?.status)
    for (opened in listOf(alarms, open())) {
      val alarm = checkNotNull(opened.find(airport.id))
      assertEquals(eight, alarm.scheduledAt)
      assertNull(alarm.snoozedUntil)
      assertEquals(3, alarm.revision)
      assertEquals("g2", alarm.lastTimeChangedBy)
      assertEquals("g2", alarm.lastModifiedBy)
      assertEquals("Taxi", alarm.label)
      assertEquals("g1", alarm.createdBy)
    }
    assertEquals(eight, phone.rings[airport.id])
  }

  @Test
  fun aDisabledAlarmMovesSilentlyAndStaysOff() {
    val alarms = open()
    alarms.answer(airport)
    alarms.setEnabled(airport.id, false)

    val moved = alarms.update(request("r2", 2, AlarmChanges(scheduledAt = six)))
    assertEquals(UpdateAnswer.Status.Applied, moved?.status)
    val alarm = checkNotNull(alarms.find(airport.id))
    assertEquals(six, alarm.scheduledAt)
    assertFalse(alarm.enabled)
    assertFalse(airport.id in phone.rings)
    assertEquals(six, phone.skips[airport.id])
  }

  @Test
  fun nothingIsAppliedAtOrAfterTheDeadline() {
    val alarms = open()
    alarms.answer(airport)
    val before = alarms.current.value
    // A move from 07:00 to 08:00 expires at 07:00, so it cannot add a second ring at 08:00.
    val later = request("r2", 1, AlarmChanges(scheduledAt = eight))
    assertEquals(seven, later.deadline)
    now = seven
    assertNull(alarms.update(later))
    // A move to 06:00 expires at 06:00.
    now = six
    assertNull(alarms.update(request("r3", 1, AlarmChanges(scheduledAt = six.plusSeconds(1)), deadline = six)))
    assertEquals(before, alarms.current.value)
    assertEquals(seven, phone.rings[airport.id])
    assertTrue(alarms.undeliveredUpdates().isEmpty())
    assertTrue(open().undeliveredUpdates().isEmpty())

    // Just before its deadline, the same kind of move applies.
    now = six.minusMillis(1)
    val early = checkNotNull(alarms.update(request("r4", 1, AlarmChanges(scheduledAt = six), deadline = six)))
    assertEquals(UpdateAnswer.Status.Applied, early.status)
    assertEquals(six, phone.rings[airport.id])
  }

  @Test
  fun aSnoozeAfterTheRequestDoesNotExtendItsDeadline() {
    val alarms = open()
    alarms.answer(airport)
    // The request was made before the alarm rang and snoozed.
    val rename = request("r2", 1, taxi, deadline = seven)
    now = seven
    alarms.snooze(setOf(airport.id))
    now = now.plusSeconds(60)
    assertNull(alarms.update(rename))
    assertEquals("Airport", alarms.find(airport.id)?.label)
  }

  @Test
  fun aDeletedAlarmIsNotFoundAndADeniedMoveChangesNothing() {
    val alarms = open()
    alarms.answer(airport)
    val passport = airport.copy(id = "a2", requestId = "r9", externalId = "event8")
    alarms.answer(passport)
    alarms.delete(airport.id)

    val gone = checkNotNull(alarms.update(request("r2", 1, taxi)))
    assertEquals(UpdateAnswer.Status.NotFound, gone.status)
    assertNull(gone.revision)
    val sent = updateAcknowledgement(gone)
    assertEquals("conflict", sent.getString("status"))
    assertEquals("alarm_not_found", sent.getString("code"))
    // Undo brings the alarm back as a new revision that the old request cannot change.
    alarms.undoDelete()
    assertEquals(gone, alarms.update(request("r2", 1, taxi)))
    assertEquals("Airport", alarms.find(airport.id)?.label)

    phone.allowed = false
    val before = alarms.find(passport.id)
    val denied = checkNotNull(
      alarms.update(
        UpdateRequest("r3", passport.id, "g2", 2, 1, six, AlarmChanges(scheduledAt = six))
      )
    )
    assertEquals(UpdateAnswer.Status.AccessRequired, denied.status)
    assertEquals(before, alarms.find(passport.id))
    val refused = updateAcknowledgement(denied)
    assertEquals("failed", refused.getString("status"))
    assertEquals("exact_alarm_access_required", refused.getString("code"))
    // A rename needs no new ring, so it still applies.
    val renamed = alarms.update(UpdateRequest("r4", passport.id, "g2", 3, 1, seven, taxi))
    assertEquals(UpdateAnswer.Status.Applied, renamed?.status)
    assertEquals("Taxi", alarms.find(passport.id)?.label)
  }

  @Test
  fun nullRemovesAFieldAndMetadataIsReplacedWhole() {
    val alarms = open()
    alarms.answer(airport)
    alarms.update(
      request(
        "r2",
        1,
        AlarmChanges(
          label = Change(null),
          referenceTime = Change(null),
          offsetMinutes = Change(null),
          metadata = Change(null),
        ),
      )
    )
    val cleared = checkNotNull(alarms.find(airport.id))
    assertNull(cleared.label)
    assertNull(cleared.referenceTime)
    assertNull(cleared.offsetMinutes)
    assertNull(cleared.metadata)
    assertEquals("event7", cleared.externalId)

    alarms.update(
      request(
        "r3",
        2,
        AlarmChanges(
          referenceTime = Change(eight),
          offsetMinutes = Change(60),
          metadata = Change("""{"gate":"B4"}"""),
        ),
        sequence = 3,
      )
    )
    val replaced = checkNotNull(open().find(airport.id))
    assertEquals(eight, replaced.referenceTime)
    assertEquals(60, replaced.offsetMinutes)
    assertEquals(JSONObject("""{"gate":"B4"}""").toString(), JSONObject(checkNotNull(replaced.metadata)).toString())
    assertEquals(seven, replaced.scheduledAt)
    assertEquals("g1", replaced.lastTimeChangedBy)
  }

  @Test
  fun commandsFromTheWorkerBecomeRequests() {
    val command = JSONObject(
      """
      {"request_id":"r2","alarm_id":"a1","grant_id":"g2","operation":"update_alarm","sequence":2,
       "expected_revision":2,"deadline":"2099-01-01T06:00:00Z",
       "changes":{"scheduled_at":"2099-01-01T06:00:00Z","label":null,"metadata":{"gate":"B4"},
                  "reference_time":"2099-01-01T07:30:00Z","offset_minutes":90}}
      """
    )
    val parsed = checkNotNull(updateRequest(command))
    assertEquals("r2", parsed.requestId)
    assertEquals("g2", parsed.grantId)
    assertEquals(2, parsed.sequence)
    assertEquals(2, parsed.expectedRevision)
    assertEquals(six, parsed.deadline)
    assertEquals(
      AlarmChanges(
        scheduledAt = six,
        label = Change(null),
        referenceTime = Change(Instant.parse("2099-01-01T07:30:00Z")),
        offsetMinutes = Change(90),
        metadata = Change("""{"gate":"B4"}"""),
      ),
      parsed.changes,
    )
    assertEquals(AlarmChanges(label = Change("Taxi")), updateRequest(
      JSONObject(command.toString()).put("changes", JSONObject().put("label", "Taxi"))
    )?.changes)
    // A command that is not a well-formed update, or that could ring after its deadline, is ignored.
    for (broken in listOf(
      JSONObject(command.toString()).put("operation", "set_alarm"),
      JSONObject(command.toString()).put("sequence", 1),
      JSONObject(command.toString()).put("expected_revision", JSONObject.NULL),
      JSONObject(command.toString()).put("deadline", "2099-01-01T06:00:01Z"),
      JSONObject(command.toString()).put("changes", JSONObject()),
    )) assertNull(broken.toString(), updateRequest(broken))
  }
}
