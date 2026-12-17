package com.harshtandon.alarmmcp.delivery

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Receipt
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import org.json.JSONObject

class DeliveryWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
  override fun doWork(): Result {
    val app = applicationContext as AgentAlarmApplication
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, app.noBackupFilesDir)
    if (!phone.paired()) return Result.success()
    // Whether an outage cut this contact short. A refusal is final and would not change.
    var interrupted = false
    fun attempt(contact: () -> Unit) {
      try {
        contact()
      } catch (failure: IOException) {
        if (failure !is PairingClient.Refused) interrupted = true
      }
    }
    if ("register" in tags && FirebaseApp.getApps(app).isNotEmpty()) {
      // A token failure must not block fetching work on the current connection.
      runCatching {
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = true
        val token = Tasks.await(messaging.token, 5, TimeUnit.SECONDS)
        attempt { phone.register(token) }
      }
      if (!phone.paired()) return Result.success()
    }
    // One receipt that cannot be sent must not block the others or new requests.
    fun send(receipt: Receipt) = attempt {
      phone.acknowledge(acknowledgement(receipt))
      app.alarms.markDelivered(receipt)
    }
    // The Worker stops offering a request at its deadline, so never wait to be asked again.
    app.alarms.undelivered().forEach(::send)
    attempt {
      val commands = phone.fetch()
      for (index in 0 until commands.length()) {
        val command = commands.getJSONObject(index)
        val grant = command.getString("grant_id")
        if (!phone.approved(grant) || command.getString("operation") != "set_alarm" ||
          command.getInt("sequence") != 1 || !command.isNull("expected_revision")) continue
        val changes = command.getJSONObject("changes")
        val scheduledAt = Instant.parse(changes.getString("scheduled_at"))
        if (scheduledAt != Instant.parse(command.getString("deadline"))) continue
        val alarm = Alarm(
          id = command.getString("alarm_id"),
          scheduledAt = scheduledAt,
          label = changes.optString("label").takeIf { changes.has("label") },
          requestId = command.getString("request_id"),
          createdBy = grant,
        )
        val receipt = app.alarms.answer(alarm) ?: continue
        send(receipt)
      }
    }
    if (!interrupted || !phone.paired()) return Result.success()
    if (FINISH in tags) return if (runAttemptCount < 4) Result.retry() else Result.failure()
    finishContact(app)
    return Result.failure()
  }
}

private fun acknowledgement(receipt: Receipt): JSONObject {
  val json = JSONObject()
    .put("request_id", receipt.requestId)
    .put("alarm_id", receipt.alarmId)
    .put("sequence", 1)
  return if (receipt.appliedAt == null) {
    json.put("status", "failed").put("code", "exact_alarm_access_required")
  } else {
    json.put("status", "applied").put("revision", 1).put("applied_at", receipt.appliedAt.toString())
  }
}
