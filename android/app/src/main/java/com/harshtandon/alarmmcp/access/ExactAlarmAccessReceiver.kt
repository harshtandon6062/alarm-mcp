package com.harshtandon.alarmmcp.access

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication

/** Restores alarms when the person allows exact alarms again, even if the app stays closed. */
class ExactAlarmAccessReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return
    (context.applicationContext as AgentAlarmApplication).alarms.refreshExactAlarmAccess()
  }
}
