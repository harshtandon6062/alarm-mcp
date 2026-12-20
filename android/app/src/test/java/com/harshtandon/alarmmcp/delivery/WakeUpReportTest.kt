package com.harshtandon.alarmmcp.delivery

import com.google.firebase.messaging.RemoteMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The line the app logs when a wake-up reaches it (#102). It says how long after the Worker sent it
 * the wake-up arrived and whether FCM lowered its priority, so a late alarm on a real phone can be
 * told apart from one that never arrived. It carries nothing about the alarm or the person.
 */
class WakeUpReportTest {
  private val sent = 1_797_749_884_000L // 20 December 2026, 12:28:04 IST

  @Test
  fun aPromptWakeUpSaysHowLongItTookAndItsPriority() {
    assertEquals(
      "Wake-up received 2 s after sending, high priority",
      wakeUpReport(sent, sent + 2_400, RemoteMessage.PRIORITY_HIGH, RemoteMessage.PRIORITY_HIGH),
    )
  }

  @Test
  fun aLateWakeUpThatFcmLoweredNamesBothPriorities() {
    assertEquals(
      "Wake-up received 275 s after sending, normal priority (sent as high)",
      wakeUpReport(sent, sent + 275_000, RemoteMessage.PRIORITY_NORMAL, RemoteMessage.PRIORITY_HIGH),
    )
  }

  @Test
  fun aWakeUpWithoutASendingTimeSaysItIsUnknown() {
    assertEquals(
      "Wake-up received, sending time unknown, high priority",
      wakeUpReport(0, sent, RemoteMessage.PRIORITY_HIGH, RemoteMessage.PRIORITY_HIGH),
    )
  }
}
