package com.harshtandon.alarmmcp.ringing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives the system alarm at the scheduled instant. */
class AlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {}

  companion object {
    const val EXTRA_ALARM_ID = "com.harshtandon.alarmmcp.extra.ALARM_ID"
  }
}
