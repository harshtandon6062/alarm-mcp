package com.harshtandon.alarmmcp.pairing

import java.io.File
import java.io.IOException
import java.io.Serializable
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONObject

internal data class Approval(val assistant: String, val requestId: String) : Serializable

// Blocking calls. Use Dispatchers.IO and the application's noBackupFilesDir.
internal class PairingClient(
  private val origin: String,
  private val directory: File,
  private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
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
    require(request.requestId.matches(Regex("[a-f0-9-]{36}")))
    val body = JSONObject().put("request_id", request.requestId)
    val decision = File(approvals, request.requestId)
    if (!allow) {
      post("cancel", body)
      // An earlier Allow may have been saved locally but never reached the server.
      if (!decision.delete() && decision.exists()) throw IOException("Could not clear approval")
      return
    }
    // Persist the owner's choice before the browser can obtain a grant. A lost
    // reply or process death must not leave an authorized phone ignoring it.
    approvals.mkdirs()
    val newDecision = decision.createNewFile()
    try {
      post("allow", body)
    } catch (rejected: InvalidRequest) {
      // A cancelled, expired or superseded request cannot become a new grant.
      // A rejected late retry must not remove an earlier approval.
      if (newDecision) decision.delete()
      throw rejected
    }
  }

  private class InvalidRequest : IOException()

  private val approvals = File(directory, "approved-" + Base64.getUrlEncoder().withoutPadding()
    .encodeToString(origin.toByteArray()))

  fun paired() = approvals.list()?.isNotEmpty() == true

  fun approved(grant: String) =
    grant.matches(Regex("[a-f0-9-]{36}")) && File(approvals, grant).isFile

  fun register(token: String) {
    // The last local approval may have been cancelled while Firebase supplied the token.
    if (!paired()) return
    post("register", JSONObject().put("token", token))
  }

  /** Waiting requests as `commands`, and the Worker's time as `as_of`. */
  fun fetch() = post("fetch")

  fun acknowledge(result: JSONObject) {
    post("ack", result)
  }

  fun sync(snapshot: JSONObject) {
    post("sync", snapshot)
  }

  /** The Worker answered and said no. Sending the same thing again would not help. */
  class Refused : IOException("Pairing unavailable")

  private class CodeInUse : IOException()

  private fun post(action: String, body: JSONObject = JSONObject()): JSONObject {
    val connection = connect(URL("$origin/phone/$action"))
    try {
      connection.connectTimeout = 10_000
      connection.readTimeout = 10_000
      connection.instanceFollowRedirects = false
      connection.doOutput = true
      connection.requestMethod = "POST"
      connection.setRequestProperty("Content-Type", "application/json")
      connection.setRequestProperty("Authorization", "Bearer ${installationKey()}")
      connection.outputStream.use { it.write(body.toString().toByteArray()) }
      val status = connection.responseCode
      if (status == 400 && action == "allow") throw InvalidRequest()
      if (status == 409 && action == "start") throw CodeInUse()
      // Allow can be saved before the grant is installed. Browser completion
      // repairs the grant, so let the bounded follow-up register again.
      if (status == 401 && action == "register") throw IOException("Registration pending")
      if (status in 400..499 && status != 408 && status != 429) {
        throw Refused()
      }
      if (status != 200) throw IOException("Pairing unavailable")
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
