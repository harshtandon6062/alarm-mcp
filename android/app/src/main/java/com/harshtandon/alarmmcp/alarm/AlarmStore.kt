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
    return (0 until json.length()).map { index ->
      val item = json.getJSONObject(index)
      Alarm(
        id = item.getString("id"),
        scheduledAt = Instant.ofEpochMilli(item.getLong("scheduledAt")),
        label = if (item.has("label")) item.getString("label") else null,
        snoozedUntil =
          if (item.has("snoozedUntil")) Instant.ofEpochMilli(item.getLong("snoozedUntil")) else null,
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
          .putOpt("label", it.label)
          .putOpt("snoozedUntil", it.snoozedUntil?.toEpochMilli())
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
