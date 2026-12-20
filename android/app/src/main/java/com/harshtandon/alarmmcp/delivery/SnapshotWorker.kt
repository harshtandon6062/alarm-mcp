package com.harshtandon.alarmmcp.delivery

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.AlarmOutcome
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

internal const val SNAPSHOT = "snapshot"
private const val MAX_ATTEMPTS = 5

/** Shares the current alarm list with paired assistants after it changes on this phone. */
class SnapshotWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
  override fun doWork(): Result {
    val app = applicationContext as AgentAlarmApplication
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, app.noBackupFilesDir)
    return try {
      // Only the Worker's time: fetching here would hand over waiting requests that this worker
      // never applies, and the Worker could no longer withdraw them (#111).
      if (phone.paired()) sendSnapshot(app, phone, phone.time().asOf)
      Result.success()
    } catch (_: PairingClient.Refused) {
      Result.failure()
    } catch (_: IOException) {
      // Every later change and contact sends the list too, so there is no need to try forever.
      if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }
  }
}

/** Sends the list once the phone is online. Waiting work always sends the latest list. */
internal fun shareAlarms(context: Context) {
  if (BuildConfig.WORKER_ORIGIN.isEmpty()) return
  val request =
    OneTimeWorkRequestBuilder<SnapshotWorker>()
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
  if (Build.VERSION.SDK_INT >= 31) {
    request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
  }
  WorkManager.getInstance(context)
    .enqueueUniqueWork(SNAPSHOT, ExistingWorkPolicy.REPLACE, request.build())
}

/** Blocking. An outage is retried apart from assistants' requests and never blocks them. */
internal fun shareAlarmsNow(app: AgentAlarmApplication, phone: PairingClient, asOf: Any?) {
  try {
    sendSnapshot(app, phone, asOf)
  } catch (failure: IOException) {
    if (failure !is PairingClient.Refused) shareAlarms(app)
  }
}

/** The Worker's time when it sent this reply. */
internal val JSONObject.asOf: Any? get() = opt("as_of")

/**
 * [asOf] comes from a reply received before this copy is taken. The Worker then knows how current
 * the copy is, however late it arrives.
 */
private fun sendSnapshot(app: AgentAlarmApplication, phone: PairingClient, asOf: Any?) {
  // Alarms stay on this phone until the person allows an assistant.
  if (phone.paired()) phone.sync(nextSnapshot(app, phone).put("as_of", asOf))
}

/** Numbers each copy in the order it was taken so a delayed one never replaces a newer one. */
@Synchronized
private fun nextSnapshot(app: AgentAlarmApplication, phone: PairingClient): JSONObject {
  val saved = app.getSharedPreferences("snapshot", Context.MODE_PRIVATE)
  val version = saved.getLong("version", 0) + 1
  saved.edit(commit = true) { putLong("version", version) }
  val alarms = JSONArray()
  app.alarms.current.value.forEach { alarms.put(shared(it)) }
  // Only assistants still connected to this phone may learn how their alarms ended (#29). A
  // disconnection normally forgets its assistant's records at once; this covers an interrupted one.
  val (connected, disconnected) = app.alarms.outcomes.value.partition { phone.approved(it.createdBy) }
  disconnected.map { it.createdBy }.toSet().forEach(app.alarms::forgetOutcomesOf)
  val outcomes = JSONArray()
  connected.forEach { outcomes.put(shared(it)) }
  return JSONObject().put("version", version).put("alarms", alarms).put("outcomes", outcomes)
}

/** How an assistant's alarm ended, without its label or custom metadata. */
private fun shared(outcome: AlarmOutcome) =
  JSONObject()
    .put("alarm_id", outcome.alarmId)
    .put("created_by", outcome.createdBy)
    .put("scheduled_at", outcome.scheduledAt.toString())
    .put("outcome", outcome.kind.shared)
    .put("outcome_at", outcome.at.toString())
    // JSONObject leaves out a null value.
    .put("external_source", outcome.externalSource)
    .put("external_id", outcome.externalId)

/** Current alarms only. Recent alarms never leave the phone. */
private fun shared(alarm: Alarm) =
  JSONObject()
    .put("alarm_id", alarm.id)
    .put("revision", alarm.revision)
    .put("enabled", alarm.enabled)
    .put("scheduled_at", alarm.scheduledAt.toString())
    // JSONObject leaves out a null value.
    .put("snoozed_until", alarm.snoozedUntil?.toString())
    .put("label", alarm.label)
    .put("created_by", alarm.createdBy)
    .put("last_modified_by", alarm.lastModifiedBy)
    .put("last_modified_at", alarm.lastModifiedAt.toString())
    .put("last_time_changed_by", alarm.lastTimeChangedBy)
    .put("external_source", alarm.externalSource)
    .put("external_id", alarm.externalId)
    .put("reference_time", alarm.referenceTime?.toString())
    .put("offset_minutes", alarm.offsetMinutes)
    .put("metadata", alarm.metadata?.let(::JSONObject))
