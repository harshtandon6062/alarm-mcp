package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.delivery.acknowledgement
import com.harshtandon.alarmmcp.delivery.creationRequest
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AlarmDeliveryTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "delivery").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val request = Alarm("alarm", now.plusSeconds(1), requestId = "r1")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private fun open(register: (Alarm) -> Unit): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) = register(alarm)
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) = Unit
    }
    return Alarms(AlarmStore(directory), RecentStore(directory), scheduler, ReceiptStore(directory)) { now }
  }

  @Test
  fun receiverSeesAnAlarmThatFiresDuringRegistration() {
    lateinit var alarms: Alarms
    val started = CountDownLatch(1)
    val receiver = FutureTask<Alarm?> {
      started.countDown()
      alarms.receive(request.id)
    }
    alarms = open {
      now = request.scheduledAt
      Thread(receiver).start()
      assertTrue(started.await(2, TimeUnit.SECONDS))
      try {
        // An unsynchronized lookup used to return null before registration completed.
        assertEquals(request.id, receiver.get(200, TimeUnit.MILLISECONDS)?.id)
      } catch (_: TimeoutException) {
        // A synchronized receiver can complete once this call returns.
      }
    }
    val receipt = checkNotNull(alarms.answer(request))
    assertEquals(request.id, receiver.get(2, TimeUnit.SECONDS)?.id)
    assertEquals(receipt, alarms.undelivered().single())
  }

  // Process death must bypass ordinary exception handling.
  private class ProcessStopped : Error()

  private fun interruptRegistration() {
    try {
      open { throw ProcessStopped() }.answer(request)
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Reopen only persisted state, as if Android killed the registering process.
    }
  }

  @Test
  fun deliveryAfterProcessDeathProvesRegistrationWithoutSchedulingAgain() {
    val appliedAt = now
    interruptRegistration()
    now = request.scheduledAt
    val restarted = open { fail("Cannot schedule at the deadline") }
    assertTrue(restarted.current.value.isEmpty())
    assertTrue(restarted.undelivered().isEmpty())
    assertNull(restarted.receive("other"))
    assertEquals(request.id, restarted.receive(request.id)?.id)
    val receipt = restarted.undelivered().single()
    assertEquals(appliedAt, receipt.appliedAt)
    restarted.dismiss(setOf(request.id))
    assertEquals(receipt, open { fail("Cannot replay a dismissed alarm") }.answer(request))
  }

  @Test
  fun aFailedRetryDoesNotBlockOtherAlarmsAfterRestart() {
    val due = Alarm("due", now.plusMillis(100), requestId = "r2")
    val next = Alarm("next", now.plusSeconds(2), requestId = "r3")
    val original = open { if (it.id != due.id) throw ProcessStopped() }
    val receipt = checkNotNull(original.answer(due))
    // Both registrations reached Android without a recorded result.
    for (alarm in listOf(request, next)) {
      try {
        original.answer(alarm)
        fail("Expected an interrupted registration")
      } catch (_: ProcessStopped) {
        // Leave the registration in the same state as a stopped process.
      }
    }

    now = due.scheduledAt
    val restarted = open { if (it.id == request.id) throw IllegalStateException("Limit reached") }
    assertEquals(due.id, restarted.receive(due.id)?.id)
    assertEquals(receipt, restarted.answer(due))
    assertEquals(next.id, restarted.find(next.id)?.id)
    assertNull(restarted.find(request.id))
    assertTrue(restarted.undelivered().none { it.requestId == request.requestId })

    val retried = mutableListOf<String>()
    val recovered = open { retried.add(it.id) }
    assertEquals(listOf(request.id), retried)
    assertEquals(request.id, recovered.find(request.id)?.id)
  }

  @Test
  fun interruptedFutureRegistrationRetriesWithTheSameAlarmIdentity() {
    interruptRegistration()
    val registrations = mutableListOf<String>()
    val restarted = open { registrations.add(it.id) }
    assertEquals(request.id, restarted.current.value.single().id)
    assertEquals(restarted.undelivered().single(), restarted.answer(request))
    assertEquals(listOf(request.id), registrations)
  }

  @Test
  fun restoringAccessAfterProcessDeathRegistersEachAssistantAlarmOnce() {
    val confirmed = Alarm("confirmed", now.plusSeconds(2), requestId = "r2", createdBy = "grant")
    val original = open {}
    val receipt = checkNotNull(original.answer(confirmed))
    original.markDelivered(receipt)
    interruptRegistration()

    // Android removed the schedule. The grant broadcast starts a fresh process, then the app resumes.
    val registrations = mutableListOf<String>()
    val restarted = open { registrations.add(it.id) }
    restarted.refreshExactAlarmAccess()
    restarted.refreshExactAlarmAccess()

    assertEquals(listOf(request.id, confirmed.id), registrations)
    assertEquals(listOf(request.id, confirmed.id), restarted.current.value.map { it.id })
    assertEquals(receipt.copy(delivered = true), restarted.answer(confirmed))
    assertEquals(request.id, restarted.undelivered().single().alarmId)
  }

  @Test
  fun aFailedRestoreDoesNotBlockAnotherAlarmOrRetryTheFirstOneLate() {
    val next = Alarm("next", now.plusSeconds(2), requestId = "r2")
    val original = open {}
    original.answer(request)
    original.answer(next)

    val restored = mutableListOf<String>()
    val restarted = open {
      if (it.id == request.id && now < request.scheduledAt) throw IllegalStateException("Limit reached")
      restored.add(it.id)
    }
    restarted.refreshExactAlarmAccess()
    now = request.scheduledAt
    restarted.refreshExactAlarmAccess()

    assertEquals(listOf(next.id), restored)
    assertEquals(original.undelivered(), restarted.undelivered())
  }

  @Test
  fun aTemporaryRegistrationFailureGivesNoReceiptAndDoesNotStopTheBatch() {
    val alarms = open { if (it.id == request.id) throw IllegalStateException("Limit reached") }
    assertNull(alarms.answer(request))
    assertNull(alarms.find(request.id))
    assertTrue(alarms.undelivered().isEmpty())
    val next = Alarm("next", now.plusSeconds(2), requestId = "r2")
    assertEquals(now, alarms.answer(next)?.appliedAt)

    val restarted = open { fail("A failed first attempt must wait for redelivery") }
    assertEquals(next.id, restarted.current.value.single().id)
    assertEquals(next.requestId, restarted.undelivered().single().requestId)
    assertEquals(now, open {}.answer(request)?.appliedAt)
  }

  @Test
  fun aFailedManualSaveDoesNotCreateAnAlarmOnRestart() {
    val alarms = open { throw IllegalStateException("Limit reached") }
    assertEquals(SaveResult.SchedulingUnavailable, alarms.save(request.scheduledAt))
    assertTrue(alarms.current.value.isEmpty())
    val restarted = open { fail("A failed manual save cannot silently schedule later") }
    assertTrue(restarted.current.value.isEmpty())
    assertTrue(restarted.undelivered().isEmpty())
  }

  @Test
  fun rejectedRegistrationLeavesOnlyTheFailureReceiptAfterRestart() {
    val alarms = open { throw SecurityException() }
    val rejected = checkNotNull(alarms.answer(request))
    assertNull(rejected.appliedAt)
    val restarted = open { fail("Must not retry a rejected registration") }
    assertTrue(restarted.current.value.isEmpty())
    assertNull(restarted.receive(request.id))
    assertEquals(rejected, restarted.answer(request))
  }

  // Harsh's decision of 18 December 2026 (#58): the phone says a late request was not set, so the
  // assistant is not told that the alarm may still ring.
  @Test
  fun pastDueRequestLeavesNoAlarmAndIsAnsweredTooLate() {
    val alarms = open { fail("Past-due request reached Android") }
    now = request.scheduledAt.plusSeconds(1)
    val late = checkNotNull(alarms.answer(request))
    assertTrue(late.tooLate)
    assertEquals(request.requestId, late.requestId)
    assertEquals(request.id, late.alarmId)
    assertNull(late.appliedAt)
    assertNull(alarms.find(request.id))
    assertTrue(alarms.current.value.isEmpty())
    val sent = acknowledgement(late)
    assertEquals("failed", sent.getString("status"))
    assertEquals("too_late", sent.getString("code"))
    assertEquals("r1", sent.getString("request_id"))
    assertTrue(sent.isNull("applied_at"))
    assertEquals(listOf(late), alarms.undelivered())
    // The answer stays until the Worker has it, and a restart never schedules the request.
    val restarted = open { fail("Past-due registration survived restart") }
    assertEquals(listOf(late), restarted.undelivered())
    assertEquals(late, restarted.answer(request))
    assertNull(restarted.find(request.id))
  }

  @Test
  fun anInterruptedRegistrationReadAfterItsTimeIsNotAnsweredTooLate() {
    interruptRegistration()
    now = request.scheduledAt.plusSeconds(1)
    // Android may already hold this alarm and ring it, so the phone cannot say it was not set.
    val restarted = open { fail("Cannot schedule after the deadline") }
    assertNull(restarted.answer(request))
    assertTrue(restarted.undelivered().isEmpty())
  }

  // #127: a creation moved later keeps its first time as the deadline (#17). If the app stops while
  // registering it and restarts after that deadline, Android may hold the alarm, which only its
  // broadcast can show, but registering it again would set it after the request had expired.
  @Test
  fun anInterruptedCreationMovedLaterIsNotRegisteredAgainAfterItsDeadline() {
    val deadline = request.scheduledAt
    val moved = request.copy(scheduledAt = now.plusSeconds(3600))
    try {
      open { throw ProcessStopped() }.answer(moved, deadline)
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Reopen only persisted state, as if Android killed the registering process.
    }
    now = deadline.plusSeconds(1)
    val restarted = open { fail("Registered after the request's deadline") }
    assertNull(restarted.find(moved.id))
    assertTrue(restarted.undelivered().isEmpty())
    assertNull(restarted.answer(moved, deadline))
    // Android held it from before the deadline, so it rings at its new time.
    now = moved.scheduledAt
    assertEquals(moved.id, restarted.receive(moved.id)?.id)
  }

  @Test
  fun anInterruptedCreationMovedLaterIsRegisteredAgainBeforeItsDeadline() {
    val deadline = request.scheduledAt
    val moved = request.copy(scheduledAt = now.plusSeconds(3600))
    try {
      open { throw ProcessStopped() }.answer(moved, deadline)
      fail("Did not reach Android registration")
    } catch (_: ProcessStopped) {
      // Reopen only persisted state, as if Android killed the registering process.
    }
    now = deadline.minusMillis(500)
    val registered = mutableListOf<Instant>()
    val restarted = open { registered += it.scheduledAt }
    assertEquals(listOf(moved.scheduledAt), registered)
    assertEquals(moved.id, restarted.current.value.single().id)
  }

  // #17: a change folded into a creation the phone never fetched can move it later, but the request
  // still ends at its first time, so it never rings for an assistant whose request had expired.
  @Test
  fun aCreationMovedLaterIsSetForItsNewTimeOnlyBeforeItsDeadline() {
    val command = JSONObject(
      """
      {"operation":"set_alarm","request_id":"r1","alarm_id":"alarm","grant_id":"g1","sequence":1,
       "expected_revision":null,"deadline":"2099-01-01T00:00:01Z",
       "changes":{"scheduled_at":"2099-01-01T01:00:00Z","label":"Taxi"}}
      """
    )
    val (moved, deadline) = checkNotNull(creationRequest(command))
    assertEquals(request.scheduledAt, deadline)
    assertEquals(Instant.parse("2099-01-01T01:00:00Z"), moved.scheduledAt)
    assertEquals("Taxi", moved.label)
    assertEquals("g1", moved.createdBy)
    // A deadline after the time could ring for a request that had already expired.
    assertNull(creationRequest(JSONObject(command.toString()).put("deadline", "2099-01-01T01:00:01Z")))
    assertNull(creationRequest(JSONObject(command.toString()).put("sequence", 2)))

    val late = open { fail("Request reached Android after its deadline") }
    now = deadline
    val receipt = checkNotNull(late.answer(moved, deadline))
    assertTrue(receipt.tooLate)
    assertNull(late.find(moved.id))
    assertEquals(receipt, late.answer(moved, deadline))
    directory.deleteRecursively()
    directory.mkdirs()

    now = deadline.minusSeconds(1)
    val registered = mutableListOf<Alarm>()
    val alarms = open { registered += it }
    val set = checkNotNull(alarms.answer(moved, deadline))
    assertFalse(set.tooLate)
    assertEquals(listOf(moved.scheduledAt), registered.map { it.scheduledAt })
    assertEquals(moved.scheduledAt, alarms.find(moved.id)?.scheduledAt)
  }
}
