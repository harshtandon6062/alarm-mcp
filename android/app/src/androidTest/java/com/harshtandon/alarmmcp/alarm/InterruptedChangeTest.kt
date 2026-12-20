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

/** A process restart loses memory but Android still holds the last ring it accepted for each ID. */
class InterruptedChangeTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "changes").toFile()
  private var now = Instant.parse("2099-01-01T05:00:00Z")
  private val six = Instant.parse("2099-01-01T06:00:00Z")
  private val seven = Instant.parse("2099-01-01T07:00:00Z")
  private val eight = Instant.parse("2099-01-01T08:00:00Z")
  private val airport = Alarm("a1", seven, "Airport", requestId = "r1", createdBy = "g1")
  private val phone = Phone()

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private class ProcessStopped : Error()

  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    var stopAt: Instant? = null
    /** Android refuses every registration for now, as when the app's alarm limit is reached. */
    var refusing = false

    override fun canScheduleExactAlarms() = true

    override fun schedule(alarm: Alarm) {
      if (refusing) throw IllegalStateException("Too many alarms")
      rings[alarm.id] = alarm.nextRing
      if (alarm.nextRing == stopAt) {
        stopAt = null
        throw ProcessStopped()
      }
    }

    override fun scheduleSkip(alarm: Alarm) = cancel(alarm.id)

    override fun cancel(id: String) {
      rings.remove(id)
    }
  }

  private fun open() =
    Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      phone,
      ReceiptStore(directory),
      CancellationStore(directory),
      UpdateStore(directory),
      OutcomeStore(directory),
    ) { now }

  private fun scheduled(): Alarms {
    val alarms = open()
    alarms.markDelivered(checkNotNull(alarms.answer(airport)))
    assertEquals(mapOf("a1" to seven), phone.rings)
    return alarms
  }

  private fun interruptedCancellation(): Cancellation {
    scheduled()
    now = now.plusSeconds(60)
    // The cancellation file was committed. The outcome and alarm files have not changed yet.
    val removed = Cancellation("c1", "a1", 2, Cancellation.Status.Removed, 2, now)
    CancellationStore(directory).write(listOf(removed))
    return removed
  }

  @Test
  fun restartFinishesRemovalBeforeSendingTheSavedCancellation() {
    val removed = interruptedCancellation()
    now = six
    val restarted = open()
    assertEquals(listOf(removed), restarted.undeliveredCancellations())
    assertNull(restarted.find("a1"))
    assertTrue(phone.rings.isEmpty())
    restarted.markDelivered(removed)

    now = seven
    val again = open()
    assertNull(again.receive("a1"))
    assertTrue(again.undeliveredCancellations().isEmpty())
    assertTrue(again.recent.value.isEmpty())
    assertEquals(AlarmOutcome.Kind.Cancelled, again.outcomes.value.single().kind)
    assertEquals(removed.appliedAt, again.outcomes.value.single().at)
  }

  @Test
  fun restartAfterDeadlineReconcilesTheTimelyRemovalAndRejectsAnInFlightRing() {
    val removed = interruptedCancellation()
    now = seven.plusSeconds(1)
    val restarted = open()
    assertEquals(removed, restarted.reconcileCancellation("c1", "a1", 2).answer)
    assertNull(restarted.receive("a1"))
    assertTrue(phone.rings.isEmpty())
    assertNull(open().find("a1"))
    assertTrue(restarted.recent.value.isEmpty())
  }

  /**
   * #131: the app stops before Android takes an assistant's new time, and on the next start Android
   * refuses it once. The next start must try again, not leave the new time unregistered until the
   * app is opened.
   */
  @Test
  fun aFailedRecoveryOfAnInterruptedRescheduleIsTriedAgainOnTheNextStart() {
    val alarms = scheduled()
    now = now.plusSeconds(60)
    phone.stopAt = eight
    try {
      alarms.update(UpdateRequest("u1", "a1", "g2", 2, 1, seven, AlarmChanges(scheduledAt = eight)))
      fail("The replacement never reached Android")
    } catch (_: ProcessStopped) {
      // Android never took it.
      phone.rings["a1"] = seven
    }

    phone.refusing = true
    open()
    assertEquals(mapOf("a1" to seven), phone.rings)

    phone.refusing = false
    open()
    assertEquals(mapOf("a1" to eight), phone.rings)
  }

  @Test
  fun earlierManualEditSurvivesAStopAsAndroidAcceptsIt() {
    checkMove(six, assistant = false)
  }

  @Test
  fun laterManualEditSurvivesAStopAsAndroidAcceptsIt() {
    checkMove(eight, assistant = false)
  }

  @Test
  fun earlierAssistantUpdateSurvivesAStopAsAndroidAcceptsIt() {
    checkMove(six, assistant = true)
  }

  @Test
  fun laterAssistantUpdateSurvivesAStopAsAndroidAcceptsIt() {
    checkMove(eight, assistant = true)
  }

  private fun checkMove(target: Instant, assistant: Boolean) {
    val alarms = scheduled()
    now = now.plusSeconds(60)
    val deadline = minOf(seven, target)
    phone.stopAt = target
    try {
      if (assistant) {
        alarms.update(UpdateRequest("u1", "a1", "g2", 2, 1, deadline, AlarmChanges(scheduledAt = target)))
      } else {
        alarms.edit("a1", target, "Airport")
      }
      fail("The replacement never reached Android")
    } catch (_: ProcessStopped) {
      assertEquals(mapOf("a1" to target), phone.rings)
    }

    // The replacement broadcast itself starts the app. No activity refresh or command retry first.
    now = target
    phone.rings.remove("a1")
    val restarted = open()
    val ringing = checkNotNull(restarted.receive("a1"))
    assertEquals(target, ringing.nextRing)
    assertEquals(2, ringing.revision)
    assertEquals(if (assistant) "g2" else "user", ringing.lastTimeChangedBy)
    assertEquals(ringing, restarted.current.value.single())
    assertTrue("No second ring at the old time", phone.rings.isEmpty())

    restarted.dismiss(setOf("a1"))
    now = target.plusSeconds(1)
    val again = open()
    assertTrue(again.current.value.isEmpty())
    assertEquals(target, again.recent.value.single().scheduledAt)
    if (assistant) {
      val answer = again.reconcileUpdate("u1", "a1", 2).answer
      assertEquals(UpdateAnswer.Status.Applied, answer.status)
      assertEquals(2, answer.revision)
      assertTrue(checkNotNull(answer.appliedAt).isBefore(deadline))
    }
  }
}
