package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An assistant's cancellation as the phone applies it, through the public alarm list. */
class CancelTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "cancel").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val ringsAt = now.plusSeconds(3600)
  private val creation = Alarm("a1", ringsAt, label = "Airport", requestId = "r1", createdBy = "g1")
  private val scheduled = mutableSetOf<String>()
  private val cancelled = mutableListOf<String>()

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private fun open(): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) {
        scheduled += alarm.id
      }
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) {
        scheduled -= id
        cancelled += id
      }
    }
    return Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      scheduler,
      ReceiptStore(directory),
      CancellationStore(directory),
    ) { now }
  }

  private fun request(revision: Int = 1, deadline: Instant = ringsAt, id: String = "c1") =
    CancelRequest(requestId = id, alarmId = "a1", sequence = 2, expectedRevision = revision, deadline = deadline)

  @Test
  fun aCancellationRemovesTheAlarmWithoutRingingOrRecent() {
    val alarms = open()
    alarms.answer(creation)
    val result = checkNotNull(alarms.cancel(request()))
    assertEquals(Cancellation.Status.Removed, result.status)
    assertEquals(2, result.revision)
    assertEquals(now, result.appliedAt)
    assertTrue(alarms.current.value.isEmpty())
    assertTrue("a1" !in scheduled)
    assertTrue(alarms.recent.value.isEmpty())
    assertNull(alarms.deleted.value)
    // A repeat gets the same answer, also after a restart.
    assertEquals(result, alarms.cancel(request()))
    assertEquals(result, open().cancel(request()))
    assertEquals(listOf(result), open().undeliveredCancellations())
  }

  @Test
  fun aCancellationBeforeItsCreationKeepsTheAlarmFromEverBeingSet() {
    val alarms = open()
    val result = checkNotNull(alarms.cancel(request()))
    // The phone never applied the creation, so it can promise the alarm was prevented.
    assertEquals(Cancellation.Status.Prevented, result.status)
    assertNull(result.revision)
    assertNull(alarms.answer(creation))
    assertNull(open().answer(creation))
    assertTrue(open().current.value.isEmpty())
    assertTrue(scheduled.isEmpty())
  }

  @Test
  fun aCancellationThatOvertookACreationAlsoStopsItsCommitmentMatch() {
    val alarms = open()
    val booked = creation.copy(id = "a0", requestId = "r0", externalSource = "calendar:work", externalId = "e1")
    alarms.answer(booked)
    val before = alarms.current.value
    // The creation for a1 would match a0's commitment, but its cancellation arrives first.
    assertEquals(Cancellation.Status.Prevented, checkNotNull(alarms.cancel(request())).status)
    val matching = creation.copy(externalSource = "calendar:work", externalId = "e1")
    assertNull(alarms.answer(matching))
    assertNull(open().answer(matching))
    assertEquals(before, open().current.value)
  }

  @Test
  fun aCancellationAfterThePersonDeletedTheAlarmDoesNotClaimItWasPrevented() {
    val alarms = open()
    val receipt = checkNotNull(alarms.answer(creation))
    alarms.delete("a1")
    val result = checkNotNull(alarms.cancel(request()))
    // The alarm was set once, so only "gone" is true, not "never set".
    assertEquals(Cancellation.Status.Absent, result.status)
    assertNull(result.revision)
    assertEquals(result, open().cancel(request()))
    // A repeat of the creation gets its first receipt and does not set the alarm again.
    assertEquals(receipt, open().answer(creation))
    assertTrue(open().current.value.isEmpty())
  }

  @Test
  fun aCancellationForAnOlderRevisionLeavesTheChangedAlarmAlone() {
    val alarms = open()
    alarms.answer(creation)
    alarms.edit("a1", ringsAt.plusSeconds(60), "Taxi")
    val result = checkNotNull(alarms.cancel(request(revision = 1)))
    assertEquals(Cancellation.Status.Conflict, result.status)
    assertEquals(2, result.revision)
    assertEquals("Taxi", alarms.find("a1")?.label)
    assertTrue("a1" in scheduled)
    assertTrue(cancelled.isEmpty())
  }

  @Test
  fun aCancellationAtOrAfterItsDeadlineIsNotApplied() {
    val alarms = open()
    alarms.answer(creation)
    now = ringsAt
    assertNull(alarms.cancel(request(deadline = ringsAt)))
    assertEquals("a1", alarms.find("a1")?.id)
    assertTrue(alarms.undeliveredCancellations().isEmpty())
  }

  @Test
  fun aSnoozeAfterTheCancellationWasSentCannotExtendItsDeadline() {
    val alarms = open()
    alarms.answer(creation)
    now = ringsAt
    alarms.snooze(setOf("a1"))
    // The assistant asked before the alarm rang, so its deadline was the original ring.
    assertNull(alarms.cancel(request(deadline = ringsAt)))
    assertEquals("a1", alarms.find("a1")?.id)
    // A cancellation made during the snooze is due at the next ring.
    val snoozed = checkNotNull(alarms.find("a1"))
    val result = checkNotNull(alarms.cancel(request(deadline = snoozed.nextRing, id = "c2")))
    assertEquals(Cancellation.Status.Removed, result.status)
    assertTrue(alarms.current.value.isEmpty())
  }

  @Test
  fun aDeliveredAnswerIsNotSentAgain() {
    val alarms = open()
    val result = checkNotNull(alarms.cancel(request()))
    alarms.markDelivered(result)
    assertTrue(open().undeliveredCancellations().isEmpty())
    assertEquals(result.copy(delivered = true), open().cancel(request()))
  }
}
