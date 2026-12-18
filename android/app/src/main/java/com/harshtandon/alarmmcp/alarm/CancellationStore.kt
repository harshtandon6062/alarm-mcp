package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import androidx.core.util.writeText
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps answers to assistants' cancellations in app-private storage. */
internal class CancellationStore(directory: File) {
  private val file = AtomicFile(File(directory, "cancellations.json"))

  fun read(): List<Cancellation> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    return (0 until json.length()).map { index ->
      val item = json.getJSONObject(index)
      Cancellation(
        requestId = item.getString("requestId"),
        alarmId = item.getString("alarmId"),
        sequence = item.getInt("sequence"),
        status = Cancellation.Status.valueOf(item.getString("status")),
        revision = if (item.isNull("revision")) null else item.getInt("revision"),
        appliedAt = Instant.parse(item.getString("appliedAt")),
        delivered = item.getBoolean("delivered"),
      )
    }
  }

  fun write(cancellations: Collection<Cancellation>) {
    val json = JSONArray()
    cancellations.forEach {
      json.put(
        JSONObject()
          .put("requestId", it.requestId)
          .put("alarmId", it.alarmId)
          .put("sequence", it.sequence)
          .put("status", it.status.name)
          .put("revision", it.revision ?: JSONObject.NULL)
          .put("appliedAt", it.appliedAt.toString())
          .put("delivered", it.delivered)
      )
    }
    file.writeText(json.toString())
  }
}
