package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredAlarmsTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test
  fun alarmsSavedBeforeAuthorshipWasRecordedKeepTheirAuthors() {
    val before = Instant.now().minusSeconds(2)
    File(context.filesDir, "alarms.json").writeText(
      """[{"id":"a","scheduledAt":4072037400000,"createdBy":"user"},
        {"id":"b","scheduledAt":4072037400001,"label":"Airport","requestId":"r",
        "createdBy":"g","appliedAt":"2026-12-14T18:00:12.345Z"}]"""
    )

    val (manual, assistant) = Alarms(context).current.value

    assertEquals(listOf("user", "user", "user"), manual.authors())
    assertEquals(listOf("g", "g", "g"), assistant.authors())
    assertEquals(listOf(1, 1), listOf(manual.revision, assistant.revision))
    assertEquals(Instant.parse("2026-12-14T18:00:12.345Z"), assistant.lastModifiedAt)
    assertTrue(manual.lastModifiedAt in before..Instant.now())
  }

  private fun Alarm.authors() = listOf(createdBy, lastModifiedBy, lastTimeChangedBy)
}
