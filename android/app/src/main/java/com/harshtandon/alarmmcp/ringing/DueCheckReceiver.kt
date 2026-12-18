package com.harshtandon.alarmmcp.ringing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication

/**
 * Android delivers this silent check soon after an alarm's time even without exact alarm access.
 * With access the ring itself is on its way, so only a check without access reports anything.
 */
class DueCheckReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    if (!alarms.hasExactAlarmAccess()) reportMissedAlarms(context, alarms)
  }
}
