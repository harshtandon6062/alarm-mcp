package com.harshtandon.alarmmcp.delivery

import android.content.Context
import android.os.Build
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.harshtandon.alarmmcp.BuildConfig

class WakeService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    if (message.data["sync"] == "1") fetchCommands(this)
  }

  override fun onNewToken(token: String) = fetchCommands(this, register = true)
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
