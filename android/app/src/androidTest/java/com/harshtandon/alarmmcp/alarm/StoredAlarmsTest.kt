package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Opens a list written by a build that did not record revisions or authors. */
class StoredAlarmsTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val directory = Files.createTempDirectory(context.cacheDir.toPath(), "stored").toFile()
  private val appliedAt = Instant.parse("2026-12-14T18:00:12.345Z")
  private val due = Instant.ofEpochMilli(4072037400000)
  private var now = due.minusSeconds(60)
  private val rings = mutableMapOf<String, Instant>()

  @After fun cleanUp() {
    directory.deleteRecursively()
  }

  private fun open(): Alarms {
    val scheduler = object : AlarmScheduler {
      override fun canScheduleExactAlarms() = true
      override fun schedule(alarm: Alarm) {
        rings[alarm.id] = alarm.nextRing
      }
      override fun scheduleSkip(alarm: Alarm) = Unit
      override fun cancel(id: String) = Unit
    }
    return Alarms(
      AlarmStore(directory),
      RecentStore(directory),
      scheduler,
      ReceiptStore(directory),
    ) { now }
  }

  private fun Alarm.authors() = listOf(createdBy, lastModifiedBy, lastTimeChangedBy)

  @Test
  fun alarmsSavedByAnOlderBuildLoadWithTheirAuthorsAndStillRing() {
    val written = Instant.now().minusSeconds(2)
    File(directory, "alarms.json").writeText(
      """[{"id":"manual","scheduledAt":4072037400000,"createdBy":"user"},
        {"id":"assistant","registering":false,"scheduledAt":4072037400000,"label":"Airport",
        "requestId":"r1","createdBy":"g1","appliedAt":"2026-12-14T18:00:12.345Z"},
        {"id":"snoozed","registering":false,"scheduledAt":4072037000000,"createdBy":"user",
        "snoozedUntil":4072037400000},
        {"id":"interrupted","registering":true,"scheduledAt":4072037400000,"requestId":"r2",
        "createdBy":"g1","appliedAt":"2026-12-14T18:00:12.345Z"}]"""
    )

    val alarms = open()
    assertEquals("The interrupted alarm was not registered again", setOf("interrupted"), rings.keys)
    alarms.refreshExactAlarmAccess()

    val ids = setOf("manual", "assistant", "snoozed", "interrupted")
    assertEquals(ids.associateWith { due }, rings)
    for (opened in listOf(alarms, open())) {
      val loaded = opened.current.value.associateBy { it.id }
      assertEquals(ids, loaded.keys)
      assertTrue(loaded.values.all { it.revision == 1 && it.enabled })
      for (id in listOf("manual", "snoozed")) {
        assertEquals(List(3) { "user" }, loaded.getValue(id).authors())
        assertTrue(loaded.getValue(id).lastModifiedAt in written..Instant.now())
      }
      for (id in listOf("assistant", "interrupted")) {
        assertEquals(List(3) { "g1" }, loaded.getValue(id).authors())
      }
      assertEquals(appliedAt, loaded.getValue("assistant").lastModifiedAt)
    }

    now = due
    assertEquals(ids, ids.mapNotNull { alarms.receive(it)?.id }.toSet())
  }
}
