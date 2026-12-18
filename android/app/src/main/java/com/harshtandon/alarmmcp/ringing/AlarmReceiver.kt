package com.harshtandon.alarmmcp.ringing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.alarm.Alarms

/** Starts ringing when Android delivers a scheduled alarm. */
class AlarmReceiver internal constructor(private val load: (Context) -> Alarms) : BroadcastReceiver() {
  constructor() : this({ (it.applicationContext as AgentAlarmApplication).alarms })

  override fun onReceive(context: Context, intent: Intent) {
    val alarmId = intent.getStringExtra(EXTRA_ALARM_ID) ?: return
    val alarms = load(context)
    val alarm = alarms.receive(alarmId) ?: return
    // Android may deliver a ring just as access is withdrawn. Ringing then would crash, and
    // ringing later would be wrong, so the alarm is reported missed instead.
    if (alarms.hasExactAlarmAccess()) RingingService.ring(context, alarm)
    else reportMissedAlarms(context, alarms)
  }

  companion object {
    const val EXTRA_ALARM_ID = "com.harshtandon.alarmmcp.extra.ALARM_ID"
  }
}
