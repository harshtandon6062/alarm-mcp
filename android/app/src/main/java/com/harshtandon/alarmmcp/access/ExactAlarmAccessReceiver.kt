package com.harshtandon.alarmmcp.access

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.ringing.reportMissedAlarms

/**
 * Restores alarms when the person allows exact alarms again, even if the app stays closed. Alarms
 * that came due meanwhile are reported missed, never rung late.
 */
class ExactAlarmAccessReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return
    reportMissedAlarms(context, (context.applicationContext as AgentAlarmApplication).alarms)
  }
}
