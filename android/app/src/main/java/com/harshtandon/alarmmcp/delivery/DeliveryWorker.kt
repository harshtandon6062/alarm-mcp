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
import com.harshtandon.alarmmcp.alarm.SaveResult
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
    if ("register" in tags && FirebaseApp.getApps(app).isNotEmpty()) {
      // A token failure must not block fetching work on the current connection.
      runCatching {
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = true
        phone.register(Tasks.await(messaging.token, 5, TimeUnit.SECONDS))
      }
    }
    return try {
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
        val ack = JSONObject()
          .put("request_id", alarm.requestId)
          .put("alarm_id", alarm.id)
          .put("sequence", 1)
        when (val result = app.alarms.schedule(alarm)) {
          is SaveResult.Saved -> ack.put("status", "applied")
            .put("revision", 1)
            .put("applied_at", checkNotNull(result.alarm.appliedAt).toString())
          SaveResult.ExactAlarmAccessRequired ->
            ack.put("status", "failed").put("code", "exact_alarm_access_required")
          SaveResult.NotInFuture -> continue
        }
        phone.acknowledge(ack)
      }
      Result.success()
    } catch (_: IOException) {
      Result.failure()
    }
  }
}
