package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps recent alarms in app-private storage, apart from the list assistants can read. */
internal class RecentStore(directory: File) {
  private val file = AtomicFile(File(directory, "recent.json"))

  fun read(): List<RecentAlarm> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    return (0 until json.length()).map(json::getJSONObject).map {
      RecentAlarm(
        id = it.getString("id"),
        scheduledAt = Instant.ofEpochMilli(it.getLong("scheduledAt")),
        label = if (it.has("label")) it.getString("label") else null,
        outcome = Outcome.valueOf(it.getString("outcome")),
        endedAt = Instant.ofEpochMilli(it.getLong("endedAt")),
      )
    }
  }

  fun write(alarms: List<RecentAlarm>) {
    val json = JSONArray()
    alarms.forEach {
      json.put(
        JSONObject()
          .put("id", it.id)
          .put("scheduledAt", it.scheduledAt.toEpochMilli())
          .putOpt("label", it.label)
          .put("outcome", it.outcome.name)
          .put("endedAt", it.endedAt.toEpochMilli())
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
