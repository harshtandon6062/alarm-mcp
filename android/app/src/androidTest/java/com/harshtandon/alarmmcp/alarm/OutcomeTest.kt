package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the alarms an assistant created ended, kept on the phone for that assistant alone (#29). The
 * list shown here is what the phone shares with the creating assistant.
 */
class OutcomeTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "outcome").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val inAnHour = now.plusSeconds(3600)

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private fun open(): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) = Unit
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) = Unit
    }
    return Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      scheduler,
      ReceiptStore(directory),
      CancellationStore(directory),
      UpdateStore(directory),
      OutcomeStore(directory),
    ) { now }
  }

  private fun Alarms.create(id: String, grant: String = "g1", at: Instant = inAnHour): Alarm {
    val alarm =
      Alarm(
        id,
        at,
        label = "Airport",
        requestId = "r-$id",
        createdBy = grant,
        externalSource = "calendar:personal",
        externalId = "event-$id",
        metadata = """{"terminal":2}""",
      )
    checkNotNull(answer(alarm))
    return alarm
  }

  private fun Alarms.shared() = outcomes.value.associate { it.alarmId to it.kind }

  @Test
  fun eachWayAnAssistantsAlarmEndsIsKeptForThatAssistant() {
    val alarms = open()
    for (id in listOf("dismissed", "missed", "skipped", "cancelled", "deleted")) alarms.create(id)
    alarms.create("other", grant = "g2")
    alarms.setEnabled("skipped", false)
    alarms.delete("deleted")
    alarms.forgetDeleted(checkNotNull(alarms.deleted.value))
    val cancelledAt = now
    checkNotNull(
      alarms.cancel(
        CancelRequest(requestId = "c1", alarmId = "cancelled", sequence = 2, expectedRevision = 1, deadline = inAnHour)
      )
    )
    now = inAnHour.plusSeconds(5)
    alarms.dismiss(setOf("dismissed", "other"))
    alarms.miss(setOf("missed"))
    alarms.skipPassed()
    assertEquals(
      mapOf(
        "dismissed" to AlarmOutcome.Kind.Dismissed,
        "missed" to AlarmOutcome.Kind.Missed,
        "skipped" to AlarmOutcome.Kind.Skipped,
        "cancelled" to AlarmOutcome.Kind.Cancelled,
        "deleted" to AlarmOutcome.Kind.Deleted,
        "other" to AlarmOutcome.Kind.Dismissed,
      ),
      alarms.shared(),
    )
    val cancelled = alarms.outcomes.value.single { it.alarmId == "cancelled" }
    assertEquals(
      AlarmOutcome(
        alarmId = "cancelled",
        createdBy = "g1",
        scheduledAt = inAnHour,
        kind = AlarmOutcome.Kind.Cancelled,
        at = cancelledAt,
        externalSource = "calendar:personal",
        externalId = "event-cancelled",
      ),
      cancelled,
    )
    assertEquals("g2", alarms.outcomes.value.single { it.alarmId == "other" }.createdBy)
    // A skipped alarm ended at its time, whenever the phone noticed.
    assertEquals(inAnHour, alarms.outcomes.value.single { it.alarmId == "skipped" }.at)
    // Deletions and cancellations still stay out of Recent.
    assertEquals(setOf("dismissed", "missed", "skipped", "other"), alarms.recent.value.map { it.id }.toSet())
    // They outlast a restart.
    assertEquals(alarms.outcomes.value.toSet(), open().outcomes.value.toSet())
  }

  @Test
  fun alarmsThePersonCreatedAreNeverShared() {
    val alarms = open()
    val saved = alarms.save(inAnHour, "Gym") as SaveResult.Saved
    val dismissed = alarms.save(inAnHour.plusSeconds(60), "Run") as SaveResult.Saved
    alarms.delete(saved.alarm.id)
    alarms.forgetDeleted(checkNotNull(alarms.deleted.value))
    now = inAnHour.plusSeconds(61)
    alarms.dismiss(setOf(dismissed.alarm.id))
    assertTrue(alarms.outcomes.value.isEmpty())
  }

  @Test
  fun undoingADeletionLeavesNoDeletionBehind() {
    val alarms = open()
    alarms.create("a1")
    alarms.delete("a1")
    // While the person can still undo it, the deletion is not shared.
    assertTrue(alarms.outcomes.value.isEmpty())
    assertTrue(alarms.undoDelete() is SaveResult.Saved)
    assertTrue(alarms.outcomes.value.isEmpty())
    assertTrue(open().outcomes.value.isEmpty())

    alarms.delete("a1")
    alarms.forgetDeleted(checkNotNull(alarms.deleted.value))
    assertEquals(mapOf("a1" to AlarmOutcome.Kind.Deleted), alarms.shared())
  }

  @Test
  fun aDeletionIsSharedOnceItCanNoLongerBeUndone() {
    val alarms = open()
    alarms.create("a1")
    alarms.create("a2")
    alarms.delete("a1")
    // The app stopped while it offered Undo, so the offer is over.
    assertEquals(mapOf("a1" to AlarmOutcome.Kind.Deleted), open().shared())
    // A second deletion ends the first offer.
    alarms.delete("a2")
    assertEquals(mapOf("a1" to AlarmOutcome.Kind.Deleted), alarms.shared())
    // Undo after the alarm's time leaves it deleted.
    now = inAnHour.plusSeconds(1)
    assertEquals(SaveResult.NotInFuture, alarms.undoDelete())
    assertEquals(
      mapOf("a1" to AlarmOutcome.Kind.Deleted, "a2" to AlarmOutcome.Kind.Deleted),
      alarms.shared(),
    )
  }

  @Test
  fun aSnoozedOutcomeExpiresSevenDaysAfterTheFinalRing() {
    val alarms = open()
    alarms.create("flight")
    val ids = setOf("flight")
    now = inAnHour
    assertEquals(ids, alarms.snooze(ids))
    now = inAnHour.plusSeconds(600)
    assertEquals(ids, alarms.snooze(ids))
    val finalRing = inAnHour.plusSeconds(1200)
    now = finalRing.plusSeconds(5)
    alarms.dismiss(ids)

    val expiry = finalRing.plus(Duration.ofDays(7))
    now = expiry.minusSeconds(1)
    assertEquals(mapOf("flight" to AlarmOutcome.Kind.Dismissed), open().shared())
    now = expiry
    assertTrue(open().shared().isEmpty())
  }

  @Test
  fun aRecordStaysUntilSevenDaysAfterItsAlarmWasDue() {
    val alarms = open()
    val due = now.plus(Duration.ofDays(30))
    alarms.create("early", at = due)
    alarms.create("rang")
    // Deleted a month before its time.
    alarms.delete("early")
    alarms.forgetDeleted(checkNotNull(alarms.deleted.value))
    now = inAnHour.plusSeconds(5)
    alarms.dismiss(setOf("rang"))

    now = inAnHour.plus(Duration.ofDays(7)).minusSeconds(1)
    assertEquals(setOf("early", "rang"), open().shared().keys)
    now = inAnHour.plus(Duration.ofDays(7))
    assertEquals(setOf("early"), open().shared().keys)
    now = due.plus(Duration.ofDays(7)).minusSeconds(1)
    assertEquals(setOf("early"), open().shared().keys)
    now = due.plus(Duration.ofDays(7))
    val later = open()
    assertTrue(later.outcomes.value.isEmpty())
    later.dropExpiredRecent()
    assertTrue(later.outcomes.value.isEmpty())
  }

  @Test
  fun disconnectingAnAssistantForgetsItsRecordsOnly() {
    val alarms = open()
    alarms.create("a1")
    alarms.create("a2", grant = "g2")
    now = inAnHour.plusSeconds(5)
    alarms.dismiss(setOf("a1", "a2"))
    alarms.forgetOutcomesOf("g1")
    assertEquals(mapOf("a2" to AlarmOutcome.Kind.Dismissed), alarms.shared())
    assertEquals(mapOf("a2" to AlarmOutcome.Kind.Dismissed), open().shared())
    // Pairing again makes a new grant, so nothing older comes back to it.
    assertTrue(alarms.outcomes.value.none { it.createdBy == "g1" })
  }
}
