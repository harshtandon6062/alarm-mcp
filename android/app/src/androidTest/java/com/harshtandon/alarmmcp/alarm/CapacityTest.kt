package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.delivery.acknowledgement
import com.harshtandon.alarmmcp.delivery.updateAcknowledgement
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * How many alarms the phone keeps (#128, #145): at most 100 current alarms from assistants, and as
 * many in all as Android lets the app register. Reaching either limit never touches an alarm that
 * is already set, and says clearly why a new one was not.
 */
class CapacityTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "capacity").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android, refuses a registration once the app holds [limit] alarms, even a replacement. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    var limit = Int.MAX_VALUE

    override fun canScheduleExactAlarms() = true

    override fun schedule(alarm: Alarm) {
      if (rings.size >= limit) {
        throw IllegalStateException(
          "Maximum limit of concurrent alarms 500 reached for uid: u0a217, callingPackage: test"
        )
      }
      rings[alarm.id] = alarm.nextRing
    }
    override fun scheduleSkip(alarm: Alarm) {
      rings.remove(alarm.id)
    }
    override fun cancel(id: String) {
      rings.remove(id)
    }
  }

  private val phone = Phone()

  private fun open() =
    Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      phone,
      ReceiptStore(directory),
      CancellationStore(directory),
      UpdateStore(directory),
    ) { now }

  private fun request(id: String, grant: String = "g1", minutes: Long = 60) =
    Alarm(id, now.plusSeconds(minutes * 60), "Alarm $id", requestId = "r-$id", createdBy = grant)

  @Test
  fun assistantsShareOneHundredCurrentAlarmsAndManualAlarmsDoNotCount() {
    val alarms = open()
    repeat(60) { checkNotNull(alarms.answer(request("a$it", "g1"))) }
    repeat(40) { checkNotNull(alarms.answer(request("b$it", "g2"))) }
    // One of them turned off still counts, and manual alarms never do.
    alarms.setEnabled("b0", false)
    repeat(30) { assertEquals(SaveResult.Saved::class, alarms.save(now.plusSeconds(600L + it))::class) }
    val before = alarms.current.value
    val rings = phone.rings.toMap()

    val refused = checkNotNull(alarms.answer(request("over", "g2")))
    assertNull(refused.appliedAt)
    assertEquals(Receipt.Refusal.AssistantLimit, refused.refusal)
    val ack = acknowledgement(refused)
    assertEquals("failed", ack.getString("status"))
    assertEquals("alarm_limit_reached", ack.getString("code"))
    // Nothing changed, a repeat gets the same answer, and so does the phone after a restart.
    assertEquals(before, alarms.current.value)
    assertEquals(rings, phone.rings)
    assertEquals(refused, alarms.answer(request("over", "g2")))
    assertEquals(refused, open().answer(request("over", "g2")))
    assertEquals(before, open().current.value)

    // The person can still add alarms, and deleting an assistant's alarm makes room again.
    assertEquals(SaveResult.Saved::class, alarms.save(now.plusSeconds(900))::class)
    alarms.delete("a0")
    val next = checkNotNull(alarms.answer(request("next", "g1")))
    assertNull(next.refusal)
    assertEquals(now, next.appliedAt)
  }

  @Test
  fun atTheLimitARequestForAKnownCommitmentStillGetsTheExistingAlarm() {
    val alarms = open()
    repeat(99) { alarms.answer(request("a$it")) }
    val commitment =
      request("event", minutes = 90).copy(externalSource = "calendar:work", externalId = "e7")
    alarms.answer(commitment)
    val again = request("again", "g2").copy(externalSource = "calendar:work", externalId = "e7")
    val existing = checkNotNull(alarms.answer(again))
    assertEquals(commitment.id, existing.existingAlarmId)
    assertNull(existing.refusal)
  }

  @Test
  fun whenAndroidHoldsAllItAllowsNewAlarmsAndChangesAreRefusedAndSetAlarmsStay() {
    val alarms = open()
    val manual = (alarms.save(now.plusSeconds(600), "Manual") as SaveResult.Saved).alarm
    checkNotNull(alarms.answer(request("assistant")))
    alarms.save(now.plusSeconds(1_200), "Off")
    val off = alarms.current.value.single { it.label == "Off" }
    alarms.setEnabled(off.id, false)
    phone.limit = phone.rings.size
    val before = alarms.current.value
    val rings = phone.rings.toMap()

    assertEquals(SaveResult.TooManyAlarms, alarms.save(now.plusSeconds(1_800), "New"))
    assertEquals(SaveResult.TooManyAlarms, alarms.edit(manual.id, now.plusSeconds(2_400), "Moved"))
    assertEquals(SaveResult.TooManyAlarms, alarms.setEnabled(off.id, true))

    val refused = checkNotNull(alarms.answer(request("full")))
    assertNull(refused.appliedAt)
    assertEquals(Receipt.Refusal.PhoneFull, refused.refusal)
    assertEquals("phone_alarm_limit_reached", acknowledgement(refused).getString("code"))
    assertEquals(refused, open().answer(request("full")))

    val moved =
      checkNotNull(
        alarms.update(
          UpdateRequest(
            requestId = "u1",
            alarmId = "assistant",
            grantId = "g1",
            sequence = 2,
            expectedRevision = 1,
            deadline = now.plusSeconds(3_600),
            changes = AlarmChanges(scheduledAt = now.plusSeconds(3_000)),
          )
        )
      )
    assertEquals(UpdateAnswer.Status.PhoneFull, moved.status)
    val updateAck = updateAcknowledgement(moved)
    assertEquals("failed", updateAck.getString("status"))
    assertEquals("phone_alarm_limit_reached", updateAck.getString("code"))

    // Every alarm already set is just as it was, on the phone and with Android.
    assertEquals(before, alarms.current.value)
    assertEquals(before, open().current.value)
    assertEquals(rings, phone.rings)
    assertFalse(alarms.current.value.any { it.label == "New" })
  }

  @Test
  fun anUndoneDeletionThatAndroidHasNoRoomForComesBackOff() {
    val alarms = open()
    val manual = (alarms.save(now.plusSeconds(600), "Manual") as SaveResult.Saved).alarm
    alarms.delete(manual.id)
    alarms.save(now.plusSeconds(900), "Taken")
    phone.limit = phone.rings.size
    assertEquals(SaveResult.TooManyAlarms, alarms.undoDelete())
    assertFalse(checkNotNull(alarms.find(manual.id)).enabled)
  }
}
