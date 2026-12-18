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
 * Recovering alarms after the phone restarts (#11), with a controlled clock and phone. A restart
 * loses every alarm Android held, so each test reboots into a phone that holds nothing.
 */
class RecoveryTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "recovery").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val airport =
    Alarm("airport", now.plusSeconds(60), "Airport", requestId = "r1", createdBy = "g1")
  private val coffee =
    Alarm("coffee", now.plusSeconds(30), "Coffee", requestId = "r2", createdBy = "g1")
  private val passport = Alarm("passport", now.plusSeconds(3_600), "Take passport")
  private val gym = Alarm("gym", now.plusSeconds(7_200), "Gym")

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android, keeps one broadcast for each alarm, which either rings or stays silent. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    val skips = mutableMapOf<String, Instant>()
    var scheduled = 0
    var allowed = true

    override fun canScheduleExactAlarms() = allowed

    override fun schedule(alarm: Alarm) {
      if (!allowed) throw SecurityException("Exact alarms are not allowed")
      scheduled++
      skips.remove(alarm.id)
      rings[alarm.id] = alarm.nextRing
    }

    override fun scheduleSkip(alarm: Alarm) {
      cancel(alarm.id)
      skips[alarm.id] = alarm.nextRing
    }

    override fun cancel(id: String) {
      rings.remove(id)
      skips.remove(id)
    }
  }

  private var phone = Phone()

  /** Opens only what was persisted, as after a restart. */
  private fun open() =
    Alarms(AlarmStore(directory), RecentStore(directory), phone, ReceiptStore(directory)) { now }

  /** Saves Airport and Take passport, snoozes Coffee once it rings and turns Gym off. */
  private fun setUp(): Alarms {
    val alarms = open()
    listOf(airport, coffee).forEach { checkNotNull(alarms.answer(it)) }
    alarms.save(passport.scheduledAt, passport.label)
    alarms.save(gym.scheduledAt, gym.label)
    val gymId = alarms.current.value.single { it.label == gym.label }.id
    alarms.setEnabled(gymId, false)
    now = coffee.scheduledAt
    assertEquals(coffee.id, alarms.receive(coffee.id)?.id)
    assertEquals(setOf(coffee.id), alarms.snooze(setOf(coffee.id)))
    return alarms
  }

  /** The phone restarts after [offFor] seconds. Android forgets every alarm it held. */
  private fun reboot(offFor: Long): Alarms {
    phone = Phone()
    now = now.plusSeconds(offFor)
    return open()
  }

  private fun Alarms.byLabel(label: String?) = current.value.single { it.label == label }

  @Test
  fun aRebootRestoresEachEnabledRingOnceIncludingASnooze() {
    val before = setUp()
    val listed = before.current.value
    val receipts = before.undelivered().toSet()
    val snoozedUntil = checkNotNull(before.find(coffee.id)?.snoozedUntil)

    val after = reboot(offFor = 20)
    assertTrue("Nothing is missed", after.recoverAfterReboot().isEmpty())

    val passportId = after.byLabel(passport.label).id
    assertEquals(
      mapOf(
        coffee.id to snoozedUntil,
        airport.id to airport.scheduledAt,
        passportId to passport.scheduledAt,
      ),
      phone.rings,
    )
    assertEquals("Each ring is registered once", 3, phone.scheduled)
    assertEquals(
      "A disabled alarm still moves to Recent silently at its time",
      mapOf(after.byLabel(gym.label).id to gym.scheduledAt),
      phone.skips,
    )
    for (opened in listOf(after, open())) {
      assertEquals("The list is unchanged", listed, opened.current.value)
      assertTrue(opened.recent.value.isEmpty())
      assertEquals(receipts, opened.undelivered().toSet())
    }

    // Opening the app afterwards must not register anything again.
    after.refreshExactAlarmAccess()
    after.refreshExactAlarmAccess()
    assertEquals(3, phone.scheduled)
  }

  @Test
  fun alarmsDueWhileThePhoneWasOffAreMissedAndNeverRingLate() {
    val before = setUp()
    val receipts = before.undelivered().toSet()
    val passportId = before.byLabel(passport.label).id
    val gymId = before.byLabel(gym.label).id
    val snoozedUntil = checkNotNull(before.find(coffee.id)?.snoozedUntil)
    // Gym comes due while the phone is off too, still turned off.
    now = now.plusSeconds(5)
    before.edit(gymId, now.plusSeconds(60), gym.label)

    // Off past Airport, Coffee's snooze and Gym, but not Take passport.
    val after = reboot(offFor = 900)
    assertTrue(snoozedUntil.isBefore(now))
    val missed = after.recoverAfterReboot()

    assertEquals(setOf(airport.id, coffee.id), missed.map { it.id }.toSet())
    assertEquals(mapOf(passportId to passport.scheduledAt), phone.rings)
    assertTrue(phone.skips.isEmpty())
    for (opened in listOf(after, open())) {
      assertEquals(listOf(passportId), opened.current.value.map { it.id })
      assertEquals(
        mapOf(
          airport.id to Outcome.Missed,
          coffee.id to Outcome.Missed,
          gymId to Outcome.Skipped,
        ),
        opened.recent.value.associate { it.id to it.outcome },
      )
      assertEquals("Receipts stay as the assistant was told", receipts, opened.undelivered().toSet())
    }
    // A ring request that still arrives for a missed alarm rings nothing.
    assertNull(after.receive(airport.id))
    assertNull(after.receive(coffee.id))
    assertFalse(after.recoverAfterReboot().any { it.id == airport.id })
  }

  @Test
  fun withoutExactAlarmAccessAfterARebootTheRingsReturnOnceAccessDoes() {
    setUp()
    val snoozedUntil = checkNotNull(open().find(coffee.id)?.snoozedUntil)

    val after = reboot(offFor = 20)
    phone.allowed = false
    assertTrue(after.recoverAfterReboot().isEmpty())
    assertFalse(after.canScheduleExactAlarms.value)
    assertTrue(phone.rings.isEmpty())

    phone.allowed = true
    after.refreshExactAlarmAccess()
    after.refreshExactAlarmAccess()
    val passportId = after.byLabel(passport.label).id
    assertEquals(
      mapOf(
        coffee.id to snoozedUntil,
        airport.id to airport.scheduledAt,
        passportId to passport.scheduledAt,
      ),
      phone.rings,
    )
    assertEquals(3, phone.scheduled)
  }
}
