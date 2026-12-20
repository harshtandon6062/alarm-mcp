package com.harshtandon.alarmmcp.delivery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.ringing.notifyMissedAlarm
import java.util.concurrent.TimeUnit

class WakeService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    if (message.data["sync"] != "1") return
    // Lets a real phone's log show whether a wake-up came late or never came (#102).
    Log.i(
      "AgentAlarm",
      wakeUpReport(message.sentTime, System.currentTimeMillis(), message.priority, message.originalPriority),
    )
    fetchCommands(this)
  }

  override fun onNewToken(token: String) = fetchCommands(this, register = true)
}

/** Pushes can be lost while the phone is off, so a restart also counts as contact. */
/** After a restart, gives Android back the alarms it forgot and tells the person what was missed. */
class RestartReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
    try {
      val alarms = (context.applicationContext as AgentAlarmApplication).alarms
      val missed = alarms.recoverAfterReboot()
      val withoutAccess = !alarms.canScheduleExactAlarms.value
      missed.forEach { notifyMissedAlarm(context, it, withoutAccess) }
    } finally {
      fetchCommands(context)
    }
  }
}

internal fun fetchCommands(context: Context, register: Boolean = false) {
  if (BuildConfig.WORKER_ORIGIN.isEmpty()) return
  val request = OneTimeWorkRequestBuilder<DeliveryWorker>()
  if (register) request.addTag("register")
  if (Build.VERSION.SDK_INT >= 31) {
    request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
  }
  WorkManager.getInstance(context).enqueue(request.build())
}

internal const val FINISH = "finish"

/**
 * Finishes a contact that an outage cut short, once the phone is online. It ends on success or
 * after five tries, then waits for the next contact, so it never becomes polling.
 */
internal fun finishContact(context: Context) {
  val request = OneTimeWorkRequestBuilder<DeliveryWorker>()
    .addTag(FINISH)
    .addTag("register")
    // Give the browser time to complete Allow before the first retry.
    .setInitialDelay(30, TimeUnit.SECONDS)
    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    .build()
  WorkManager.getInstance(context).enqueueUniqueWork(FINISH, ExistingWorkPolicy.KEEP, request)
}

/**
 * Describes a wake-up's arrival for the log (#102): how long after the Worker sent it the wake-up
 * arrived, and whether FCM lowered its priority, which Firebase documents as the way to spot a
 * deprioritized message. It names nothing about the alarm, the request or the person.
 */
internal fun wakeUpReport(sentAt: Long, receivedAt: Long, priority: Int, originalPriority: Int): String {
  fun name(priority: Int) = when (priority) {
    RemoteMessage.PRIORITY_HIGH -> "high"
    RemoteMessage.PRIORITY_NORMAL -> "normal"
    else -> "unknown"
  }
  val delay = if (sentAt > 0) " ${(receivedAt - sentAt) / 1000} s after sending" else ", sending time unknown"
  val lowered = if (priority != originalPriority) " (sent as ${name(originalPriority)})" else ""
  return "Wake-up received$delay, ${name(priority)} priority$lowered"
}
