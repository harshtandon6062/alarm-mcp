package com.harshtandon.alarmmcp.pairing

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONObject

internal data class Approval(val assistant: String, val requestId: String)

// Blocking calls. Use Dispatchers.IO and the application's noBackupFilesDir.
internal class PairingClient(private val origin: String, private val directory: File) {
  private val random = SecureRandom()

  init {
    val url = URL(origin)
    require(url.protocol == "https" || origin == "http://127.0.0.1:8787")
    require(url.userInfo == null && url.file.isEmpty() && url.ref == null)
  }

  fun start(): String {
    repeat(4) {
      val code = random.nextInt(1_000_000).toString().padStart(6, '0')
      try {
        post("start", JSONObject().put("code", code))
        return code
      } catch (_: CodeInUse) {
        // A second installation may already have reserved these digits.
      }
    }
    throw IOException("No code available")
  }

  fun pending(): Approval? {
    val response = post("status")
    if (response.getString("status") == "waiting") return null
    check(response.getString("status") == "pending")
    return Approval(response.getString("assistant"), response.getString("request_id"))
  }

  fun decide(request: Approval, allow: Boolean) {
    post(if (allow) "allow" else "cancel", JSONObject().put("request_id", request.requestId))
  }

  private class CodeInUse : IOException()

  private fun post(action: String, body: JSONObject = JSONObject()): JSONObject {
    val connection = URL("$origin/phone/$action").openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 10_000
      connection.instanceFollowRedirects = false
      connection.doOutput = true
      connection.requestMethod = "POST"
      connection.setRequestProperty("Content-Type", "application/json")
      connection.setRequestProperty("Authorization", "Bearer ${installationKey()}")
      connection.outputStream.use { it.write(body.toString().toByteArray()) }
      if (connection.responseCode == 409) throw CodeInUse()
      if (connection.responseCode != 200) throw IOException("Pairing unavailable")
      return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
    } finally {
      connection.disconnect()
    }
  }

  private fun installationKey(): String = synchronized(PairingClient::class.java) {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    val file = File(directory, "installation-" + encoder.encodeToString(origin.toByteArray()))
    if (!file.exists()) {
      val temp = File.createTempFile("installation", null, directory)
      temp.writeText(encoder.encodeToString(ByteArray(32).also(random::nextBytes)))
      check(temp.renameTo(file))
    }
    file.readText()
  }
}
