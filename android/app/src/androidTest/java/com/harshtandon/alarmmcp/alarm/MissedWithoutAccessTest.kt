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
 * Alarms that come due while exact alarm access is off (#40), with a controlled clock and phone.
 * Withdrawing access stops the app and Android drops every exact ring, so each test opens the
 * saved alarms again as a new process would.
 */
class MissedWithoutAccessTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "missed").toFile()
  private var now = Instant.parse("2099-01-01T00:00:00Z")
  private val coffeeAt = now.plusSeconds(30)
  private val passportAt = now.plusSeconds(3_600)

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  /** Like Android: exact rings need access, silent checks after an alarm's time do not. */
  private class Phone : AlarmScheduler {
    val rings = mutableMapOf<String, Instant>()
    val skips = mutableMapOf<String, Instant>()
    val checks = mutableMapOf<String, Instant>()
    var allowed = true

    override fun canScheduleExactAlarms() = allowed

    override fun schedule(alarm: Alarm) {
      if (!allowed) throw SecurityException("Exact alarms are not allowed")
      skips.remove(alarm.id)
      rings[alarm.id] = alarm.nextRing
    }

    override fun scheduleSkip(alarm: Alarm) {
      cancel(alarm.id)
      skips[alarm.id] = alarm.nextRing
    }

    override fun scheduleDueCheck(alarm: Alarm) {
      checks[alarm.id] = alarm.nextRing
    }

    val followUps = mutableMapOf<String, Instant>()

    override fun scheduleFollowUpCheck(alarm: Alarm, at: Instant) {
      followUps[alarm.id] = at
    }

    override fun cancel(id: String) {
      rings.remove(id)
      skips.remove(id)
      checks.remove(id)
    }

    /** The person turns exact alarms off. Android stops the app and drops its exact rings. */
    fun withdraw() {
      allowed = false
      rings.clear()
    }
  }

  private val phone = Phone()

  /** Opens only what was persisted, as a new process does. */
  private fun open() =
    Alarms(AlarmStore(directory), RecentStore(directory), phone, ReceiptStore(directory)) { now }

  private fun Alarms.idOf(label: String) = current.value.single { it.label == label }.id

  /** Saves Coffee, due in 30 seconds, and Take passport, due in an hour. */
  private fun setUp(): Pair<String, String> {
    val alarms = open()
    alarms.save(coffeeAt, "Coffee")
    alarms.save(passportAt, "Take passport")
    return alarms.idOf("Coffee") to alarms.idOf("Take passport")
  }

  private fun Alarms.outcomes() = recent.value.associate { it.id to it.outcome }

  @Test
  fun anAlarmThatComesDueWithoutAccessIsMissedAndNeverRingsLate() {
    val (coffee, passport) = setUp()
    phone.withdraw()
    now = coffeeAt.plusSeconds(300)

    val alarms = open()
    val missed = alarms.refreshExactAlarmAccess()

    assertEquals(listOf(coffee), missed.map { it.id })
    assertFalse(alarms.canScheduleExactAlarms.value)
    for (opened in listOf(alarms, open())) {
      assertEquals(listOf(passport), opened.current.value.map { it.id })
      assertEquals(mapOf(coffee to Outcome.Missed), opened.outcomes())
    }
    assertEquals("Reported once", emptyList<Alarm>(), alarms.refreshExactAlarmAccess())

    phone.allowed = true
    assertTrue(alarms.refreshExactAlarmAccess().isEmpty())
    assertEquals("Only the future alarm rings", mapOf(passport to passportAt), phone.rings)
    assertNull("A late request rings nothing", alarms.receive(coffee))
  }

  @Test
  fun withoutAccessEachFutureAlarmGetsACheckAtItsTime() {
    val (coffee, passport) = setUp()
    phone.withdraw()

    open().refreshExactAlarmAccess()

    assertEquals(mapOf(coffee to coffeeAt, passport to passportAt), phone.checks)
    assertTrue(phone.rings.isEmpty())
  }

  @Test
  fun accessReturnedAfterAnAlarmCameDueReportsItMissedInsteadOfRingingIt() {
    val (coffee, passport) = setUp()
    phone.withdraw()
    now = coffeeAt.plusSeconds(120)
    phone.allowed = true

    val alarms = open()
    val missed = alarms.refreshExactAlarmAccess()

    assertEquals(listOf(coffee), missed.map { it.id })
    assertEquals(mapOf(passport to passportAt), phone.rings)
    assertEquals(mapOf(coffee to Outcome.Missed), open().outcomes())
  }

  /**
   * #130: access comes back within a minute of an alarm it kept from ringing, before the silent
   * checks report it. The ring may look in flight, so the alarm is not reported yet, but a check
   * after that minute must report it, even if the app is never opened.
   */
  @Test
  fun accessReturnedWithinAMinuteOfAnAlarmLeavesACheckThatReportsItMissed() {
    for (seconds in listOf(10L, 30L, 59L)) {
      directory.deleteRecursively()
      directory.mkdirs()
      phone.allowed = true
      phone.followUps.clear()
      now = Instant.parse("2099-01-01T00:00:00Z")
      val (coffee, passport) = setUp()
      phone.withdraw()
      now = coffeeAt.plusSeconds(seconds)
      phone.allowed = true

      val alarms = open()
      assertTrue("$seconds s: still in flight", alarms.refreshExactAlarmAccess().isEmpty())
      val check = checkNotNull(phone.followUps[coffee]) { "$seconds s: no follow-up check" }
      assertTrue("$seconds s: check inside the minute", check.isAfter(coffeeAt.plus(Alarms.IN_FLIGHT)))
      assertFalse("$seconds s: the future alarm needs none", passport in phone.followUps)

      // The check runs in a new process, as the app may have stopped meanwhile.
      now = check
      assertEquals(listOf(coffee), open().refreshExactAlarmAccess().map { it.id })
      assertEquals(mapOf(coffee to Outcome.Missed), open().outcomes())
    }
  }

  @Test
  fun aRingThatAndroidIsAboutToDeliverIsLeftToRing() {
    val (coffee, _) = setUp()
    now = coffeeAt.plusSeconds(10)

    val alarms = open()
    assertTrue(alarms.refreshExactAlarmAccess().isEmpty())

    assertTrue(alarms.current.value.any { it.id == coffee })
    assertEquals(coffee, alarms.receive(coffee)?.id)
  }

  @Test
  fun anAlarmStillRingingAfterTheAppRestartsKeepsRingingWhileAccessRemains() {
    val (coffee, _) = setUp()
    now = coffeeAt.plusSeconds(240)

    val alarms = open()
    assertTrue(alarms.refreshExactAlarmAccess(ringing = setOf(coffee)).isEmpty())

    assertTrue(alarms.current.value.any { it.id == coffee })
    assertTrue(alarms.recent.value.isEmpty())
  }

  @Test
  fun anAlarmThatWasOffWhenItCameDueWithoutAccessIsSkippedSilently() {
    val first = open()
    first.save(coffeeAt, "Coffee")
    val coffee = first.idOf("Coffee")
    first.setEnabled(coffee, false)
    phone.withdraw()
    now = coffeeAt.plusSeconds(300)

    val alarms = open()
    assertTrue(alarms.refreshExactAlarmAccess().isEmpty())

    assertEquals(mapOf(coffee to Outcome.Skipped), alarms.outcomes())
    assertTrue(phone.checks.isEmpty())
  }
}
