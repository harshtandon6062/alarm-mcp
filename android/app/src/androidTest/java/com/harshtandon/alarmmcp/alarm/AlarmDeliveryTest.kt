package com.harshtandon.alarmmcp.alarm

import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmDeliveryTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Test
  fun pastDueRequestLeavesNoAlarmOrReceipt() {
    val alarms = Alarms(context)
    val request = Alarm("past", Instant.now().minusSeconds(1), requestId = "r1")
    assertNull(alarms.answer(request))
    assertNull(alarms.find(request.id))
    assertTrue(alarms.undelivered().isEmpty())
    assertNull(context.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock)
  }
}
