package com.harshtandon.alarmmcp.delivery

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.CancelRequest
import com.harshtandon.alarmmcp.alarm.Cancellation
import com.harshtandon.alarmmcp.alarm.Receipt
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.io.IOException
import java.time.Instant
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
    if ("register" in tags) {
      // A token failure must not block fetching work on the current connection.
      runCatching { app.pushToken() }.getOrNull()?.let { token ->
        attempt { phone.register(token) }
      }
      if (!phone.paired()) return Result.success()
    }
    // One receipt that cannot be sent must not block the others or new requests.
    fun send(receipt: Receipt) = attempt {
      phone.acknowledge(acknowledgement(receipt))
      app.alarms.markDelivered(receipt)
    }
    fun send(cancellation: Cancellation) = attempt {
      phone.acknowledge(acknowledgement(cancellation))
      app.alarms.markDelivered(cancellation)
    }
    // The Worker stops offering a request at its deadline, so never wait to be asked again.
    app.alarms.undelivered().forEach(::send)
    app.alarms.undeliveredCancellations().forEach(::send)
    attempt {
      val reply = phone.fetch()
      val received = reply.getJSONArray("commands")
      // A cancellation goes first, so its alarm is never set only to be removed again.
      val commands = (0 until received.length())
        .map(received::getJSONObject)
        .sortedBy { it.getString("operation") != "cancel_alarm" }
      for (command in commands) {
        val grant = command.getString("grant_id")
        if (phone.approved(grant) && command.getString("operation") == "cancel_alarm") {
          val cancellation = app.alarms.cancel(
            CancelRequest(
              requestId = command.getString("request_id"),
              alarmId = command.getString("alarm_id"),
              sequence = command.getInt("sequence"),
              expectedRevision = command.getInt("expected_revision"),
              deadline = Instant.parse(command.getString("deadline")),
            )
          ) ?: continue
          send(cancellation)
          continue
        }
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
          externalSource = changes.optString("external_source").takeIf { changes.has("external_source") },
          externalId = changes.optString("external_id").takeIf { changes.has("external_id") },
          referenceTime =
            changes.optString("reference_time").takeIf { changes.has("reference_time") }
              ?.let(Instant::parse),
          offsetMinutes = if (changes.has("offset_minutes")) changes.getInt("offset_minutes") else null,
          metadata = changes.optJSONObject("metadata")?.toString(),
        )
        val receipt = app.alarms.answer(alarm) ?: continue
        send(receipt)
      }
      // Confirmations go first because an assistant may be waiting for one. The list is sent even
      // if nothing changed, because an assistant may have asked for it.
      shareAlarmsNow(app, phone, reply.asOf)
    }
    if (!interrupted || !phone.paired()) return Result.success()
    if (FINISH in tags) return if (runAttemptCount < 4) Result.retry() else Result.failure()
    finishContact(app)
    return Result.failure()
  }
}

private fun acknowledgement(cancellation: Cancellation): JSONObject {
  val json = JSONObject()
    .put("request_id", cancellation.requestId)
    .put("alarm_id", cancellation.alarmId)
    .put("operation", "cancel_alarm")
    .put("sequence", cancellation.sequence)
    .put("applied_at", cancellation.appliedAt.toString())
  return when (cancellation.status) {
    Cancellation.Status.Removed -> json.put("status", "applied").put("revision", cancellation.revision)
    Cancellation.Status.Prevented -> json.put("status", "prevented")
    Cancellation.Status.Absent -> json.put("status", "absent")
    Cancellation.Status.Conflict ->
      json.put("status", "conflict").put("code", "stale_revision")
        .put("current_revision", cancellation.revision)
  }
}

internal fun acknowledgement(receipt: Receipt): JSONObject {
  val json = JSONObject()
    .put("request_id", receipt.requestId)
    .put("alarm_id", receipt.alarmId)
    .put("sequence", 1)
  return if (receipt.tooLate) {
    json.put("status", "failed").put("code", "too_late")
  } else if (receipt.appliedAt == null) {
    json.put("status", "failed").put("code", "exact_alarm_access_required")
  } else if (receipt.existingAlarmId != null) {
    json
      .put("status", "existing")
      .put("existing_alarm_id", receipt.existingAlarmId)
      .put("revision", receipt.existingRevision)
      .put("applied_at", receipt.appliedAt.toString())
  } else {
    json.put("status", "applied").put("revision", 1).put("applied_at", receipt.appliedAt.toString())
  }
}
