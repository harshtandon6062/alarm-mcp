package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's answers when the Worker asks, after a request's deadline, what became of a request it
 * never heard about (#19). The phone answers from what it kept, or says it never had the request.
 */
class ReconcileTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "reconcile").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val ringsAt = now.plusSeconds(3600)
  private val creation = Alarm("a1", ringsAt, label = "Airport", requestId = "r1", createdBy = "g1")
  private val scheduled = mutableSetOf<String>()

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
      }
    }
    return Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      scheduler,
      ReceiptStore(directory),
      CancellationStore(directory),
      UpdateStore(directory),
    ) { now }
  }

  @Test
  fun aCreationThePhoneNeverHadIsReportedNotDeliveredAndCanNeverBeSetLater() {
    val alarms = open()
    now = ringsAt.plusSeconds(60)
    val first = checkNotNull(alarms.reconcileCreation("r1", "a1"))
    assertTrue("The first answer is new, so the person is told once", first.firstTime)
    assertTrue(first.answer.notDelivered)
    assertNull(first.answer.appliedAt)
    // The answer goes to the Worker until it accepts it, also after a restart.
    assertEquals(listOf(first.answer), open().undelivered())
    // Asking again, even after a restart, gets the same answer and no second notice.
    assertEquals(Reconciled(first.answer, firstTime = false), open().reconcileCreation("r1", "a1"))
    // A copy of the request that was still on its way can never set the alarm.
    now = ringsAt.minusSeconds(60)
    assertEquals(first.answer, open().answer(creation))
    assertTrue(open().current.value.isEmpty())
    assertTrue(scheduled.isEmpty())
  }

  @Test
  fun aCreationThePhoneSetGetsItsSavedReceiptAgain() {
    val alarms = open()
    val receipt = checkNotNull(alarms.answer(creation))
    alarms.markDelivered(receipt)
    now = ringsAt.plusSeconds(60)
    // The Worker never got the receipt, so it asks. The alarm already rang and is in Recent.
    alarms.dismiss(setOf("a1"))
    val answer = checkNotNull(open().reconcileCreation("r1", "a1"))
    assertFalse(answer.firstTime)
    assertEquals(receipt.appliedAt, answer.answer.appliedAt)
    assertFalse(answer.answer.notDelivered)
  }

  @Test
  fun aCreationWhoseRegistrationWasInterruptedStaysUncertain() {
    val alarms = open()
    // The app stopped after handing the alarm to Android but before saving it.
    AlarmStore(directory).write(emptyList(), registering = listOf(creation))
    now = ringsAt.plusSeconds(60)
    assertNull("Android may still ring it", open().reconcileCreation("r1", "a1"))
    assertTrue(alarms.undelivered().isEmpty())
  }

  @Test
  fun aChangeThePhoneNeverHadIsReportedNotDeliveredAndARepeatGetsItsFirstAnswer() {
    val alarms = open()
    alarms.answer(creation)
    now = ringsAt.plusSeconds(60)
    val update = checkNotNull(alarms.reconcileUpdate("u1", "a1", 2))
    assertTrue(update.firstTime)
    assertEquals(UpdateAnswer.Status.NotDelivered, update.answer.status)
    assertNull(update.answer.revision)
    assertEquals(Reconciled(update.answer, firstTime = false), open().reconcileUpdate("u1", "a1", 2))
    assertEquals(listOf(update.answer), open().undeliveredUpdates())

    val cancellation = checkNotNull(alarms.reconcileCancellation("c1", "a1", 3))
    assertTrue(cancellation.firstTime)
    assertEquals(Cancellation.Status.NotDelivered, cancellation.answer.status)
    assertEquals(
      Reconciled(cancellation.answer, firstTime = false),
      open().reconcileCancellation("c1", "a1", 3),
    )
    assertEquals(listOf(cancellation.answer), open().undeliveredCancellations())
    // Nothing changed: the alarm keeps its revision.
    assertEquals(1, open().find("a1")?.revision)
  }

  @Test
  fun aCancellationThePhoneNeverHadDoesNotStopACreation() {
    val alarms = open()
    checkNotNull(alarms.reconcileCancellation("c1", "a1", 2))
    // Only a cancellation the phone applied stops a creation that arrives after it.
    assertEquals(creation.id, checkNotNull(open().answer(creation)).alarmId)
    assertEquals("a1", open().find("a1")?.id)
  }

  @Test
  fun aChangeThePhoneAnsweredGetsThatAnswerAgain() {
    val alarms = open()
    alarms.answer(creation)
    val renamed =
      checkNotNull(
        alarms.update(
          UpdateRequest("u1", "a1", "g1", 2, 1, ringsAt, AlarmChanges(label = Change("Taxi")))
        )
      )
    val removed =
      checkNotNull(alarms.cancel(CancelRequest("c1", "a1", 3, 2, ringsAt)))
    now = ringsAt.plusSeconds(60)
    assertEquals(Reconciled(renamed, firstTime = false), open().reconcileUpdate("u1", "a1", 2))
    assertEquals(Reconciled(removed, firstTime = false), open().reconcileCancellation("c1", "a1", 3))
  }
}
