package com.harshtandon.alarmmcp.alarm

import android.util.AtomicFile
import androidx.core.util.writeText
import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keeps answers to assistants' requests in app-private storage, without labels or alarm times. */
internal class ReceiptStore(directory: File) {
  private val file = AtomicFile(File(directory, "receipts.json"))

  fun read(): List<Receipt> {
    if (!file.baseFile.exists()) return emptyList()
    val json = JSONArray(file.readFully().decodeToString())
    return (0 until json.length()).map { index ->
      val item = json.getJSONObject(index)
      Receipt(
        requestId = item.getString("requestId"),
        alarmId = item.getString("alarmId"),
        appliedAt = item.optString("appliedAt").takeIf { it.isNotEmpty() }?.let(Instant::parse),
        delivered = item.getBoolean("delivered"),
        existingAlarmId = item.optString("existingAlarmId").takeIf { item.has("existingAlarmId") },
        existingRevision = if (item.has("existingRevision")) item.getInt("existingRevision") else null,
        tooLate = item.optBoolean("tooLate"),
        notDelivered = item.optBoolean("notDelivered"),
        refusal = item.optString("refusal").takeIf { item.has("refusal") }?.let(Receipt.Refusal::valueOf),
      )
    }
  }

  fun write(receipts: Collection<Receipt>) {
    val json = JSONArray()
    receipts.forEach {
      json.put(
        JSONObject()
          .put("requestId", it.requestId)
          .put("alarmId", it.alarmId)
          .put("appliedAt", it.appliedAt?.toString())
          .put("delivered", it.delivered)
          .putOpt("existingAlarmId", it.existingAlarmId)
          .putOpt("existingRevision", it.existingRevision)
          .putOpt("tooLate", it.tooLate.takeIf { late -> late })
          .putOpt("notDelivered", it.notDelivered.takeIf { never -> never })
          .putOpt("refusal", it.refusal?.name)
      )
    }
    file.writeText(json.toString())
  }
}
