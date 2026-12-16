package com.harshtandon.alarmmcp

import android.app.Application
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.delivery.shareAlarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AgentAlarmApplication : Application() {
  val alarms: Alarms by lazy { Alarms(this) }

  override fun onCreate() {
    super.onCreate()
    // Also runs at every start, in case the app stopped between a change and sharing it.
    CoroutineScope(Dispatchers.Default).launch {
      alarms.current.collect { shareAlarms(this@AgentAlarmApplication) }
    }
  }
}
