package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import androidx.core.util.writeText
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps answers to assistants' updates in app-private storage, without the changes themselves. */
internal class UpdateStore(directory: File) {
  private val file = AtomicFile(File(directory, "updates.json"))

  fun read(): List<UpdateAnswer> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    return (0 until json.length()).map { index ->
      val item = json.getJSONObject(index)
      UpdateAnswer(
        requestId = item.getString("requestId"),
        alarmId = item.getString("alarmId"),
        sequence = item.getInt("sequence"),
        status = UpdateAnswer.Status.valueOf(item.getString("status")),
        revision = if (item.has("revision")) item.getInt("revision") else null,
        answeredAt = Instant.parse(item.getString("answeredAt")),
        delivered = item.getBoolean("delivered"),
      )
    }
  }

  fun write(answers: Collection<UpdateAnswer>) {
    val json = JSONArray()
    answers.forEach {
      json.put(
        JSONObject()
          .put("requestId", it.requestId)
          .put("alarmId", it.alarmId)
          .put("sequence", it.sequence)
          .put("status", it.status.name)
          .putOpt("revision", it.revision)
          .put("answeredAt", it.answeredAt.toString())
          .put("delivered", it.delivered)
      )
    }
    file.writeText(json.toString())
  }
}
