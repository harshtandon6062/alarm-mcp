package com.harshtandon.alarmmcp

import android.app.Application
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.harshtandon.alarmmcp.access.AlarmVolume
import com.harshtandon.alarmmcp.access.AndroidAlarmStream
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.delivery.shareAlarms
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AgentAlarmApplication : Application() {
  @Volatile internal var pushToken: () -> String? = {
    if (FirebaseApp.getApps(this).isEmpty()) null
    else {
      val messaging = FirebaseMessaging.getInstance()
      messaging.isAutoInitEnabled = true
      Tasks.await(messaging.token, 5, TimeUnit.SECONDS)
    }
  }

  val alarms: Alarms by lazy { Alarms(this) }

  val alarmVolume: AlarmVolume by lazy { AlarmVolume(AndroidAlarmStream(this)) }

  override fun onCreate() {
    super.onCreate()
    // Also runs at every start, in case the app stopped between a change and sharing it.
    CoroutineScope(Dispatchers.Default).launch {
      // Sharing must never stop the app, which may be ringing.
      alarms.current.collect { runCatching { shareAlarms(this@AgentAlarmApplication) } }
    }
    // An assistant's alarm can end, or its deletion stop being undoable, without changing the list.
    CoroutineScope(Dispatchers.Default).launch {
      alarms.outcomes.collect { runCatching { shareAlarms(this@AgentAlarmApplication) } }
    }
  }
}
