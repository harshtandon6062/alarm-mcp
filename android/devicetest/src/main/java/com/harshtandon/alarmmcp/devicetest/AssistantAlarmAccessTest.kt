package com.harshtandon.alarmmcp.devicetest

import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Continue DeliveryTest#aWakeUpSchedulesOneAlarmAndConfirmsItToClaude without clearing app data. */
class AssistantAlarmAccessTest {
  @Test
  fun grantingAccessAgainRestoresTheConfirmedAssistantAlarmOnce() {
    assumeTrue(InstrumentationRegistry.getArguments().getString("assistantAlarm") == "true")
    val phone = Phone()
    val airport = Instant.parse("2099-01-15T01:30:00Z").toEpochMilli()
    phone.openApp()
    phone.see("Airport")
    waitUntil("the confirmed alarm is scheduled") { phone.nextAlarm() == airport }
    assertEquals(1, phone.scheduledRings())

    phone.denyExactAlarms()
    waitUntil("Android removes the assistant alarm") { phone.scheduledRings() == 0 }
    assertNull(phone.nextAlarm())
    phone.openApp()
    phone.see("Alarms won’t ring until")

    phone.allowExactAlarms()
    waitUntil("the original alarm is restored") { phone.nextAlarm() == airport }
    phone.device.pressHome()
    phone.openApp()
    phone.waitUntilGone("Alarms won’t ring until")
    phone.see("Airport")
    assertEquals(airport, phone.nextAlarm())
    assertEquals(1, phone.scheduledRings())
  }
}
