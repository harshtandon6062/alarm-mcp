package com.harshtandon.alarmmcp.ringing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication

/** Starts ringing when Android delivers a scheduled alarm. */
class AlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val alarmId = intent.getStringExtra(EXTRA_ALARM_ID) ?: return
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    if (alarms.receive(alarmId) != null) RingingService.ring(context, alarmId)
  }

  companion object {
    const val EXTRA_ALARM_ID = "com.harshtandon.alarmmcp.extra.ALARM_ID"
  }
}
