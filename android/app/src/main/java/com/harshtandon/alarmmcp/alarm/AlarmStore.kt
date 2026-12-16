package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the phone's alarm list in app-private storage only. */
internal class AlarmStore(directory: File) {
  private val file = AtomicFile(File(directory, "alarms.json"))

  fun read(): List<Alarm> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    // Lists saved before alarms had authorship were last written at or after their last change.
    val writtenAt = Instant.ofEpochMilli(file.baseFile.lastModified())
    return (0 until json.length()).map { index ->
      val item = json.getJSONObject(index)
      val createdBy = item.optString("createdBy", "user")
      val appliedAt = item.optString("appliedAt").takeIf { it.isNotEmpty() }?.let(Instant::parse)
      Alarm(
        id = item.getString("id"),
        scheduledAt = Instant.ofEpochMilli(item.getLong("scheduledAt")),
        label = item.optString("label").takeIf { item.has("label") },
        requestId = item.optString("requestId").takeIf { item.has("requestId") },
        createdBy = createdBy,
        appliedAt = appliedAt,
        revision = item.optInt("revision", 1),
        lastModifiedBy = item.optString("lastModifiedBy", createdBy),
        lastModifiedAt =
          item.optString("lastModifiedAt").takeIf { it.isNotEmpty() }?.let(Instant::parse)
            ?: appliedAt
            ?: writtenAt,
        lastTimeChangedBy = item.optString("lastTimeChangedBy", createdBy),
      )
    }
  }

  fun write(alarms: List<Alarm>) {
    val json = JSONArray()
    alarms.forEach {
      json.put(
        JSONObject()
          .put("id", it.id)
          .put("scheduledAt", it.scheduledAt.toEpochMilli())
          .put("label", it.label)
          .put("requestId", it.requestId)
          .put("createdBy", it.createdBy)
          .put("appliedAt", it.appliedAt?.toString())
          .put("revision", it.revision)
          .put("lastModifiedBy", it.lastModifiedBy)
          .put("lastModifiedAt", it.lastModifiedAt.toString())
          .put("lastTimeChangedBy", it.lastTimeChangedBy)
      )
    }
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
