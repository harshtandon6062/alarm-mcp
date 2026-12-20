package com.harshtandon.alarmmcp.ringing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication

/**
 * Android delivers this silent check soon after an alarm's time even without exact alarm access.
 * Without access it reports what came due. With access it reports only alarms Android lost while
 * access was off, never one that is ringing or on its way, as when the app opens (#130).
 */
class DueCheckReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    reportMissedAlarms(context, (context.applicationContext as AgentAlarmApplication).alarms)
  }
}
