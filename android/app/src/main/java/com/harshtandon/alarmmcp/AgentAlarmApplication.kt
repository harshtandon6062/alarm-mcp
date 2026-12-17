package com.harshtandon.alarmmcp

import android.app.Application
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import java.util.concurrent.TimeUnit
import com.harshtandon.alarmmcp.alarm.Alarms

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
}
