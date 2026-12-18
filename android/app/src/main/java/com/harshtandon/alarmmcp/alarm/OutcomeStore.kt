package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the outcomes of assistants' alarms in app-private storage, apart from Recent. */
internal class OutcomeStore(directory: File) {
  private val file = AtomicFile(File(directory, "outcomes.json"))

  fun read(): List<AlarmOutcome> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    return (0 until json.length()).map(json::getJSONObject).map {
      AlarmOutcome(
        alarmId = it.getString("alarmId"),
        createdBy = it.getString("createdBy"),
        scheduledAt = Instant.ofEpochMilli(it.getLong("scheduledAt")),
        kind = AlarmOutcome.Kind.valueOf(it.getString("kind")),
        at = Instant.ofEpochMilli(it.getLong("at")),
        externalSource = if (it.has("externalSource")) it.getString("externalSource") else null,
        externalId = if (it.has("externalId")) it.getString("externalId") else null,
      )
    }
  }

  fun write(outcomes: Collection<AlarmOutcome>) {
    val json = JSONArray()
    outcomes.forEach {
      json.put(
        JSONObject()
          .put("alarmId", it.alarmId)
          .put("createdBy", it.createdBy)
          .put("scheduledAt", it.scheduledAt.toEpochMilli())
          .put("kind", it.kind.name)
          .put("at", it.at.toEpochMilli())
          .putOpt("externalSource", it.externalSource)
          .putOpt("externalId", it.externalId)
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
