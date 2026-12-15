package com.harshtandon.alarmmcp

import android.app.Application
import com.harshtandon.alarmmcp.alarm.Alarms

class AgentAlarmApplication : Application() {
  val alarms: Alarms by lazy { Alarms(this) }
}
