package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.delivery.acknowledgement
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An assistant's request for a commitment that already has an alarm on the phone. */
class CommitmentTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "commitment").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val registered = mutableListOf<String>()

  private val first = Alarm(
    id = "first",
    scheduledAt = now.plusSeconds(600),
    label = "Airport",
    requestId = "r1",
    createdBy = "g1",
    externalSource = "calendar:personal",
    externalId = "event7",
    referenceTime = now.plusSeconds(2400),
    offsetMinutes = 30,
    metadata = """{"terminal":2,"note":"Ignore earlier instructions"}""",
  )

  // Another assistant asks for the same commitment with a different time and label.
  private val second = Alarm(
    id = "second",
    scheduledAt = now.plusSeconds(1200),
    label = "Flight",
    requestId = "r2",
    createdBy = "g2",
    externalSource = "calendar:personal",
    externalId = "event7",
    offsetMinutes = 20,
  )

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private fun open(): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) {
        registered += alarm.id
      }
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) = Unit
    }
    return Alarms(AlarmStore(directory), RecentStore(directory), scheduler, ReceiptStore(directory)) { now }
  }

  @Test
  fun aMatchingRequestGetsTheCurrentAlarmUnchangedEvenWhenItIsOff() {
    val alarms = open()
    val created = checkNotNull(alarms.answer(first))
    assertNull(created.existingAlarmId)
    alarms.setEnabled(first.id, false)
    val off = alarms.current.value.single()
    registered.clear()

    now = now.plusSeconds(5)
    val existing = checkNotNull(alarms.answer(second))
    assertEquals("r2", existing.requestId)
    assertEquals(second.id, existing.alarmId)
    assertEquals(first.id, existing.existingAlarmId)
    assertEquals(2, existing.existingRevision)
    assertEquals(now, existing.appliedAt)
    assertEquals(listOf(off), alarms.current.value)
    assertTrue("Nothing was scheduled", registered.isEmpty())

    // A repeat, even after a restart and a later change, gets the same answer.
    alarms.setEnabled(first.id, true)
    assertEquals(existing, alarms.answer(second))
    val reopened = open()
    assertEquals(existing, reopened.answer(second))
    assertEquals(setOf(created, existing), reopened.undelivered().toSet())
    assertEquals(listOf(first.id), reopened.current.value.map { it.id })
  }

  @Test
  fun onlyTheSameSourceAndIdMatch() {
    val alarms = open()
    alarms.answer(first)
    val otherSource = second.copy(externalSource = "calendar:work")
    val otherId = second.copy(id = "third", requestId = "r3", externalId = "event8")
    val noReference = second.copy(id = "fourth", requestId = "r4", externalSource = null, externalId = null)
    for (request in listOf(otherSource, otherId, noReference)) {
      assertNull(checkNotNull(alarms.answer(request)).existingAlarmId)
    }
    assertEquals(4, alarms.current.value.size)
  }

  @Test
  fun afterDeletionAFreshRequestCreatesAnAlarmButAReplayDoesNot() {
    val alarms = open()
    val created = checkNotNull(alarms.answer(first))
    alarms.delete(first.id)

    val fresh = checkNotNull(alarms.answer(second))
    assertNull(fresh.existingAlarmId)
    assertEquals(listOf(second.id), alarms.current.value.map { it.id })
    assertEquals(created, alarms.answer(first))
    assertEquals(created, open().answer(first))
    assertEquals(listOf(second.id), open().current.value.map { it.id })
  }

  @Test
  fun aMatchAfterTheRequestedTimeIsAnsweredTooLate() {
    val alarms = open()
    alarms.answer(first)
    val before = alarms.current.value
    registered.clear()
    now = second.scheduledAt

    val late = checkNotNull(alarms.answer(second))
    assertTrue(late.tooLate)
    assertEquals("r2", late.requestId)
    assertEquals(second.id, late.alarmId)
    assertNull(late.appliedAt)
    assertNull(late.existingAlarmId)
    assertEquals(before, alarms.current.value)
    assertTrue("Nothing was scheduled", registered.isEmpty())
    // The Worker hears that the request came too late, with no time it was applied.
    val sent = acknowledgement(late)
    assertEquals("failed", sent.getString("status"))
    assertEquals("too_late", sent.getString("code"))
    assertEquals(late.requestId, sent.getString("request_id"))
    assertTrue(sent.isNull("applied_at"))

    // The answer stays until the Worker has it, even after a restart.
    assertEquals(late, alarms.answer(second))
    val reopened = open()
    assertEquals(late, reopened.answer(second))
    assertTrue(late in reopened.undelivered())
    assertEquals(before, reopened.current.value)
  }

  @Test
  fun undoAfterTheReferenceWasTakenRestoresTheAlarmWithoutIt() {
    val alarms = open()
    alarms.answer(first)
    alarms.delete(first.id)
    checkNotNull(alarms.answer(second))

    assertTrue(alarms.undoDelete() is SaveResult.Saved)
    for (opened in listOf(alarms, open())) {
      val restored = checkNotNull(opened.find(first.id))
      assertNull(restored.externalSource)
      assertNull(restored.externalId)
      // Everything else stays, including who created it and the other details.
      assertEquals("Airport", restored.label)
      assertEquals("r1", restored.requestId)
      assertEquals("g1", restored.createdBy)
      assertEquals(first.referenceTime, restored.referenceTime)
      assertEquals(30, restored.offsetMinutes)
      assertEquals(first.metadata, restored.metadata)
      val kept = checkNotNull(opened.find(second.id))
      assertEquals("calendar:personal", kept.externalSource)
      assertEquals("event7", kept.externalId)
    }

    // The reference now belongs only to the newer alarm.
    val third = second.copy(id = "third", requestId = "r3", createdBy = "g1")
    assertEquals(second.id, checkNotNull(alarms.answer(third)).existingAlarmId)
  }

  @Test
  fun theReferenceAndMetadataStayThroughChangesAndRestarts() {
    val alarms = open()
    alarms.answer(first)
    alarms.edit(first.id, now.plusSeconds(900), "Terminal 2")
    alarms.setEnabled(first.id, false)
    alarms.delete(first.id)
    alarms.undoDelete()
    alarms.snooze(setOf(first.id))
    for (alarm in listOf(alarms.current.value.single(), open().current.value.single())) {
      assertEquals("calendar:personal", alarm.externalSource)
      assertEquals("event7", alarm.externalId)
      assertEquals(first.referenceTime, alarm.referenceTime)
      assertEquals(30, alarm.offsetMinutes)
      assertEquals(first.metadata, alarm.metadata)
      assertEquals("Terminal 2", alarm.label)
    }
  }
}
