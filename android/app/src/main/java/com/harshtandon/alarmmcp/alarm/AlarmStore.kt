package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the phone's alarm list in app-private storage only. */
internal class AlarmStore(directory: File) {
  private val file = AtomicFile(File(directory, "alarms.json"))

  /**
   * [rescheduling] holds saved alarms whose new ring was being given to Android when the app last
   * wrote, so Android may not have it.
   */
  data class Contents(
    val saved: List<Alarm>,
    val registering: List<Alarm>,
    val rescheduling: Set<String> = emptySet(),
  )

  fun read(): Contents {
    if (!file.baseFile.exists()) return Contents(emptyList(), emptyList())
    val json = JSONArray(file.readFully().decodeToString())
    // Lists saved before alarms had authorship were last written at or after their last change.
    val writtenAt = Instant.ofEpochMilli(file.baseFile.lastModified())
    val saved = mutableListOf<Alarm>()
    val registering = mutableListOf<Alarm>()
    val rescheduling = mutableSetOf<String>()
    for (index in 0 until json.length()) {
      val item = json.getJSONObject(index)
      val alarms = if (item.optBoolean("registering")) registering else saved
      if (item.optBoolean("rescheduling")) rescheduling += item.getString("id")
      val createdBy = item.optString("createdBy", "user")
      val appliedAt = item.optString("appliedAt").takeIf { it.isNotEmpty() }?.let(Instant::parse)
      alarms += Alarm(
        id = item.getString("id"),
        scheduledAt = Instant.ofEpochMilli(item.getLong("scheduledAt")),
        label = item.optString("label").takeIf { item.has("label") },
        requestId = item.optString("requestId").takeIf { item.has("requestId") },
        createdBy = createdBy,
        appliedAt = appliedAt,
        snoozedUntil =
          if (item.has("snoozedUntil")) Instant.ofEpochMilli(item.getLong("snoozedUntil")) else null,
        enabled = item.optBoolean("enabled", true),
        revision = item.optInt("revision", 1),
        lastModifiedBy = item.optString("lastModifiedBy", createdBy),
        lastModifiedAt =
          item.optString("lastModifiedAt").takeIf { it.isNotEmpty() }?.let(Instant::parse)
            ?: appliedAt
            ?: writtenAt,
        lastTimeChangedBy = item.optString("lastTimeChangedBy", createdBy),
        externalSource = item.optString("externalSource").takeIf { item.has("externalSource") },
        externalId = item.optString("externalId").takeIf { item.has("externalId") },
        referenceTime =
          item.optString("referenceTime").takeIf { item.has("referenceTime") }?.let(Instant::parse),
        offsetMinutes = if (item.has("offsetMinutes")) item.getInt("offsetMinutes") else null,
        metadata = item.optString("metadata").takeIf { item.has("metadata") },
        answerBy = if (item.has("answerBy")) Instant.ofEpochMilli(item.getLong("answerBy")) else null,
      )
    }
    return Contents(saved, registering, rescheduling)
  }

  fun write(
    alarms: List<Alarm>,
    registering: Collection<Alarm>,
    rescheduling: Set<String> = emptySet(),
  ) {
    val json = JSONArray()
    fun append(alarm: Alarm, pending: Boolean) {
      json.put(
        JSONObject()
          .put("id", alarm.id)
          .put("registering", pending)
          .apply { if (!pending && alarm.id in rescheduling) put("rescheduling", true) }
          .put("scheduledAt", alarm.scheduledAt.toEpochMilli())
          .put("label", alarm.label)
          .put("requestId", alarm.requestId)
          .put("createdBy", alarm.createdBy)
          .put("appliedAt", alarm.appliedAt?.toString())
          .putOpt("snoozedUntil", alarm.snoozedUntil?.toEpochMilli())
          .put("enabled", alarm.enabled)
          .put("revision", alarm.revision)
          .put("lastModifiedBy", alarm.lastModifiedBy)
          .put("lastModifiedAt", alarm.lastModifiedAt.toString())
          .put("lastTimeChangedBy", alarm.lastTimeChangedBy)
          .putOpt("externalSource", alarm.externalSource)
          .putOpt("externalId", alarm.externalId)
          .putOpt("referenceTime", alarm.referenceTime?.toString())
          .putOpt("offsetMinutes", alarm.offsetMinutes)
          .putOpt("metadata", alarm.metadata)
          .apply { if (pending) putOpt("answerBy", alarm.answerBy?.toEpochMilli()) }
      )
    }
    alarms.forEach { append(it, false) }
    registering.forEach { append(it, true) }
    val stream = file.startWrite()
    try {
      stream.write(json.toString().encodeToByteArray())
      file.finishWrite(stream)
    } catch (error: Exception) {
      file.failWrite(stream)
      throw error
    }
  }
}
