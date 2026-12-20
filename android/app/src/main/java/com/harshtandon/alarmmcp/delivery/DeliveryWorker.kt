package com.harshtandon.alarmmcp.delivery

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.AlarmChanges
import com.harshtandon.alarmmcp.alarm.Change
import com.harshtandon.alarmmcp.alarm.CancelRequest
import com.harshtandon.alarmmcp.alarm.Cancellation
import com.harshtandon.alarmmcp.alarm.Receipt
import com.harshtandon.alarmmcp.alarm.UpdateAnswer
import com.harshtandon.alarmmcp.alarm.UpdateRequest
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
      // An approval whose browser step can never finish now is dropped, so the phone stops
      // contacting the Worker for it (#110).
      attempt { phone.checkApprovals() }
      if (!phone.paired()) return Result.success()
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
    fun sendUpdate(answer: UpdateAnswer) = attempt {
      phone.acknowledge(updateAcknowledgement(answer))
      app.alarms.markDelivered(answer)
    }
    fun send(cancellation: Cancellation) = attempt {
      phone.acknowledge(acknowledgement(cancellation))
      app.alarms.markDelivered(cancellation)
    }
    // The Worker stops offering a request at its deadline, so never wait to be asked again.
    app.alarms.undelivered().forEach(::send)
    app.alarms.undeliveredCancellations().forEach(::send)
    app.alarms.undeliveredUpdates().forEach(::sendUpdate)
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
        if (command.optString("operation") == "update_alarm") {
          if (!phone.approved(grant)) continue
          val request = updateRequest(command) ?: continue
          app.alarms.update(request)?.let(::sendUpdate)
          continue
        }
        if (!phone.approved(grant)) continue
        val (alarm, deadline) = creationRequest(command) ?: continue
        val receipt = app.alarms.answer(alarm, deadline) ?: continue
        // The assistant hears why too, but the person may not be talking to it now.
        receipt.refusal?.let { notifyAlarmRefused(app, receipt.requestId, alarm.scheduledAt, it) }
        send(receipt)
      }
      // After a request's deadline the Worker asks what became of it (#19). The phone answers from
      // what it kept, or says it never had the request and tells the person once about an alarm
      // that was never set.
      val questions = reply.optJSONArray("reconcile")
      for (question in (0 until (questions?.length() ?: 0)).map { questions!!.getJSONObject(it) }) {
        if (!phone.approved(question.getString("grant_id"))) continue
        val requestId = question.getString("request_id")
        val alarmId = question.getString("alarm_id")
        when (question.getString("operation")) {
          "set_alarm" -> {
            val reconciled = app.alarms.reconcileCreation(requestId, alarmId) ?: continue
            if (reconciled.firstTime) {
              runCatching { Instant.parse(question.getString("scheduled_at")) }.getOrNull()?.let {
                notifyAlarmNotDelivered(app, requestId, it)
              }
            }
            send(reconciled.answer)
          }
          "update_alarm" ->
            sendUpdate(app.alarms.reconcileUpdate(requestId, alarmId, question.getInt("sequence")).answer)
          "cancel_alarm" ->
            send(app.alarms.reconcileCancellation(requestId, alarmId, question.getInt("sequence")).answer)
        }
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
    Cancellation.Status.NotDelivered -> json.put("status", "failed").put("code", "not_delivered")
  }
}

internal fun acknowledgement(receipt: Receipt): JSONObject {
  val json = JSONObject()
    .put("request_id", receipt.requestId)
    .put("alarm_id", receipt.alarmId)
    .put("sequence", 1)
  return if (receipt.notDelivered) {
    json.put("status", "failed").put("code", "not_delivered")
  } else if (receipt.tooLate) {
    json.put("status", "failed").put("code", "too_late")
  } else if (receipt.refusal != null) {
    json.put("status", "failed").put("code", receipt.refusal.code)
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

/**
 * Reads an assistant's set_alarm command as the alarm and the deadline for answering it, or returns
 * null if it is not well formed. A change folded into the request before the phone fetched it (#17)
 * can move it later than its deadline, but never earlier, so it can never ring after a time the
 * assistant's request had already expired.
 */
internal fun creationRequest(command: JSONObject): Pair<Alarm, Instant>? =
  try {
    val changes = command.getJSONObject("changes")
    val scheduledAt = Instant.parse(changes.getString("scheduled_at"))
    val deadline = Instant.parse(command.getString("deadline"))
    if (command.getString("operation") != "set_alarm" || command.getInt("sequence") != 1 ||
      !command.isNull("expected_revision") || deadline.isAfter(scheduledAt)) {
      null
    } else {
      Alarm(
        id = command.getString("alarm_id"),
        scheduledAt = scheduledAt,
        label = changes.optString("label").takeIf { changes.has("label") },
        requestId = command.getString("request_id"),
        createdBy = command.getString("grant_id"),
        externalSource = changes.optString("external_source").takeIf { changes.has("external_source") },
        externalId = changes.optString("external_id").takeIf { changes.has("external_id") },
        referenceTime =
          changes.optString("reference_time").takeIf { changes.has("reference_time") }
            ?.let(Instant::parse),
        offsetMinutes = if (changes.has("offset_minutes")) changes.getInt("offset_minutes") else null,
        metadata = changes.optJSONObject("metadata")?.toString(),
      ) to deadline
    }
  } catch (_: Exception) {
    null
  }

/**
 * Reads an assistant's update command, or returns null if it is not well formed. Its deadline may
 * not be after a new time, so the change can never add a ring that the assistant's request had
 * already expired before.
 */
internal fun updateRequest(command: JSONObject): UpdateRequest? =
  try {
    val changes = command.getJSONObject("changes")
    val scheduledAt = changes.instant("scheduled_at")
    val deadline = Instant.parse(command.getString("deadline"))
    val sequence = command.getInt("sequence")
    val expected = if (command.isNull("expected_revision")) 0 else command.getInt("expected_revision")
    val known = setOf("scheduled_at", "label", "reference_time", "offset_minutes", "metadata")
    when {
      command.getString("operation") != "update_alarm" || sequence < 2 || expected < 1 -> null
      changes.length() == 0 || changes.keys().asSequence().any { it !in known } -> null
      changes.has("scheduled_at") && changes.isNull("scheduled_at") -> null
      scheduledAt != null && deadline.isAfter(scheduledAt) -> null
      else ->
        UpdateRequest(
          requestId = command.getString("request_id"),
          alarmId = command.getString("alarm_id"),
          grantId = command.getString("grant_id"),
          sequence = sequence,
          expectedRevision = expected,
          deadline = deadline,
          changes =
            AlarmChanges(
              scheduledAt = scheduledAt,
              label = changes.change("label") { changes.getString(it) },
              referenceTime = changes.change("reference_time") { Instant.parse(changes.getString(it)) },
              offsetMinutes = changes.change("offset_minutes") { changes.getInt(it) },
              metadata = changes.change("metadata") { changes.getJSONObject(it).toString() },
            ),
        )
    }
  } catch (_: Exception) {
    // A malformed command is ignored, like any other the phone cannot apply.
    null
  }

private fun JSONObject.instant(key: String): Instant? =
  if (has(key) && !isNull(key)) Instant.parse(getString(key)) else null

/** Absent leaves the field alone, null removes it, anything else is the new value. */
private fun <T> JSONObject.change(key: String, read: (String) -> T): Change<T>? =
  when {
    !has(key) -> null
    isNull(key) -> Change(null)
    else -> Change(read(key))
  }

internal fun updateAcknowledgement(answer: UpdateAnswer): JSONObject {
  val json = JSONObject()
    .put("request_id", answer.requestId)
    .put("alarm_id", answer.alarmId)
    .put("operation", "update_alarm")
    .put("sequence", answer.sequence)
  return when (answer.status) {
    UpdateAnswer.Status.Applied ->
      json
        .put("status", "applied")
        .put("revision", answer.revision)
        .put("applied_at", answer.appliedAt.toString())
    UpdateAnswer.Status.Conflict ->
      json.put("status", "conflict").put("code", "stale_revision").put("current_revision", answer.revision)
    UpdateAnswer.Status.NotFound -> json.put("status", "conflict").put("code", "alarm_not_found")
    UpdateAnswer.Status.AccessRequired ->
      json.put("status", "failed").put("code", "exact_alarm_access_required")
    UpdateAnswer.Status.NotDelivered -> json.put("status", "failed").put("code", "not_delivered")
    UpdateAnswer.Status.PhoneFull -> json.put("status", "failed").put("code", PHONE_FULL)
  }
}

private const val PHONE_FULL = "phone_alarm_limit_reached"

/** The code the Worker passes on to the assistant. */
private val Receipt.Refusal.code
  get() =
    when (this) {
      Receipt.Refusal.AssistantLimit -> "alarm_limit_reached"
      Receipt.Refusal.PhoneFull -> PHONE_FULL
    }
