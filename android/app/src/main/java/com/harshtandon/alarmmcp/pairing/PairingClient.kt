package com.harshtandon.alarmmcp.pairing

import java.io.File
import java.io.IOException
import java.io.Serializable
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal data class Approval(val assistant: String, val requestId: String) : Serializable

/** An assistant this phone allowed. [grant] is the request ID it was allowed with. */
internal data class Assistant(
  val grant: String,
  val name: String,
  val connectedAt: Instant,
  /** Blocked on this phone, but the Worker has not confirmed it yet. */
  val disconnectPending: Boolean,
  /** When a request from this assistant last reached this phone, or null if none has yet. */
  val lastActivity: Instant? = null,
  /** Allowed on this phone, but the person has not finished connecting it in the browser yet. */
  val finishing: Boolean = false,
)

private val grantId = Regex("[a-f0-9-]{36}")

private val sixDigits = Regex("[0-9]{6}")

/** Recent request IDs kept per assistant, so a request fetched again is still recognised. */
private const val SEEN_REQUESTS = 200

// Blocking calls. Use Dispatchers.IO and the application's noBackupFilesDir.
internal class PairingClient(
  private val origin: String,
  private val directory: File,
  private val now: () -> Instant = Instant::now,
  private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
  private val random = SecureRandom()

  init {
    val url = URL(origin)
    require(url.protocol == "https" || origin == "http://127.0.0.1:8787")
    require(url.userInfo == null && url.file.isEmpty() && url.ref == null)
  }

  /**
   * Asks the Worker for a new code and returns it. The Worker picks the digits, so a phone can
   * never learn which codes other phones hold (#109). This replaces the phone's previous code.
   */
  fun start(): String {
    val code = post("start").optString("code")
    if (!code.matches(sixDigits)) throw IOException("Pairing unavailable")
    return code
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
      File(unfinished, request.requestId).delete()
      return
    }
    // Persist the owner's choice before the browser can obtain a grant. A lost
    // reply or process death must not leave an authorized phone ignoring it.
    approvals.mkdirs()
    val newDecision = decision.createNewFile()
    // Kept for the list of connected assistants.
    if (newDecision) {
      decision.writeText(request.assistant)
      // Connected only once the browser step finishes (#110).
      unfinished.mkdirs()
      File(unfinished, request.requestId).createNewFile()
    }
    try {
      post("allow", body)
    } catch (rejected: InvalidRequest) {
      // A cancelled, expired or superseded request cannot become a new grant.
      // A rejected late retry must not remove an earlier approval.
      if (newDecision) {
        decision.delete()
        File(unfinished, request.requestId).delete()
      }
      throw rejected
    }
  }

  /**
   * Asks the Worker about each saved approval (#110). One whose browser step finished is
   * connected. One whose browser step can never finish now, or that was disconnected elsewhere,
   * is removed, so the phone never lists an assistant that cannot work. Throws if the Worker
   * cannot be reached, and then changes nothing.
   */
  fun checkApprovals() {
    val grants = approvals.list().orEmpty().filter { it.matches(grantId) && !revoking(it) }
    if (grants.isEmpty()) return
    val states = post("approvals", JSONObject().put("grant_ids", JSONArray(grants)))
      .getJSONObject("approvals")
    for (grant in grants) {
      val marker = File(unfinished, grant)
      when (states.optString(grant)) {
        "connected" -> marker.delete()
        "ended" -> {
          File(approvals, grant).delete()
          File(activity, grant).delete()
          marker.delete()
        }
        "pending" -> {
          unfinished.mkdirs()
          marker.createNewFile()
        }
      }
    }
  }

  private class InvalidRequest : IOException()

  private val approvals = File(directory, "approved-" + Base64.getUrlEncoder().withoutPadding()
    .encodeToString(origin.toByteArray()))

  /** Disconnections the Worker has not confirmed. Each file is named after its grant. */
  private val revocations = File(directory, "revoking-" + Base64.getUrlEncoder().withoutPadding()
    .encodeToString(origin.toByteArray()))

  /**
   * Each assistant's activity, in a file named after its grant: when its newest request first
   * reached this phone, then the requests it has sent since, so a retry does not count again.
   */
  private val activity = File(directory, "activity-" + Base64.getUrlEncoder().withoutPadding()
    .encodeToString(origin.toByteArray()))

  /** Approvals whose browser step had not finished when last checked. Named after their grant. */
  private val unfinished = File(directory, "unfinished-" + Base64.getUrlEncoder().withoutPadding()
    .encodeToString(origin.toByteArray()))

  private fun revoking(grant: String) = File(revocations, grant).exists()

  private fun lastActivity(grant: String): Instant? =
    File(activity, grant).takeIf { it.isFile }?.readLines()?.firstOrNull()?.toLongOrNull()
      ?.let(Instant::ofEpochMilli)

  /** Notes each new request from a connected assistant as that assistant's latest activity. */
  private fun noteActivity(commands: JSONArray) {
    for (index in 0 until commands.length()) {
      val command = commands.optJSONObject(index) ?: continue
      val grant = command.optString("grant_id")
      val request = command.optString("request_id")
      if (request.isEmpty() || !approved(grant)) continue
      val file = File(activity, grant)
      val seen = if (file.isFile) file.readLines().drop(1) else emptyList()
      if (request in seen) continue
      activity.mkdirs()
      val temp = File.createTempFile("activity", null, directory)
      temp.writeText(
        (listOf(now().toEpochMilli().toString()) + (seen + request).takeLast(SEEN_REQUESTS))
          .joinToString("\n")
      )
      if (!temp.renameTo(file)) temp.delete()
    }
  }

  fun paired() = approvals.list()?.any { !revoking(it) } == true

  fun approved(grant: String) =
    grant.matches(grantId) && File(approvals, grant).isFile && !revoking(grant)

  fun assistants(): List<Assistant> {
    fun assistant(file: File, pending: Boolean) = Assistant(
      grant = file.name,
      // Approvals saved before names were kept were all for Claude, the only assistant so far.
      name = file.readText().ifBlank { "Claude" },
      connectedAt = Instant.ofEpochMilli(file.lastModified()),
      disconnectPending = pending,
      lastActivity = lastActivity(file.name),
      finishing = !pending && File(unfinished, file.name).exists(),
    )
    val pending = revocations.listFiles().orEmpty().filter { it.name.matches(grantId) }
    val connected = approvals.listFiles().orEmpty()
      .filter { it.name.matches(grantId) && !revoking(it.name) }
    return (connected.map { assistant(it, false) } + pending.map { assistant(it, true) })
      .sortedBy { it.connectedAt }
  }

  /**
   * Blocks [grant] on this phone at once, then tells the Worker. Returns whether the Worker
   * confirmed. If not, [sendRevocations] and [fetch] keep trying.
   */
  fun disconnect(grant: String): Boolean {
    require(grant.matches(grantId))
    val approval = File(approvals, grant)
    val marker = File(revocations, grant)
    // Saved before the approval goes, so a crash in between still leaves the grant blocked and
    // the revocation waiting to be sent.
    if (!marker.exists()) {
      revocations.mkdirs()
      val name = if (approval.isFile) approval.readText() else ""
      val temp = File.createTempFile("revoking", null, directory)
      temp.writeText(name)
      if (approval.isFile) temp.setLastModified(approval.lastModified())
      if (!temp.renameTo(marker)) throw IOException("Could not save disconnection")
    }
    if (!approval.delete() && approval.exists()) throw IOException("Could not remove approval")
    return try {
      sendRevocations()
      true
    } catch (_: IOException) {
      false
    }
  }

  /**
   * Sends every saved disconnection. Throws if the Worker cannot be reached or does not confirm, and
   * keeps the disconnection pending, so the grant stays blocked here and is sent again.
   */
  fun sendRevocations() {
    for (marker in revocations.listFiles().orEmpty()) {
      if (marker.name.matches(grantId)) {
        try {
          post("revoke", JSONObject().put("grant_id", marker.name))
        } catch (_: Refused) {
          // The Worker never refuses a well-formed revocation, so a refusal comes from something in
          // between, such as a proxy, and says nothing about the grant (#126). Not Refused, which
          // callers take as final.
          throw IOException("Disconnection not confirmed")
        }
        File(approvals, marker.name).delete()
        // Nothing about a disconnected assistant is kept.
        File(activity, marker.name).delete()
        File(unfinished, marker.name).delete()
      }
      marker.delete()
    }
  }

  fun register(token: String) {
    // The last local approval may have been cancelled while Firebase supplied the token.
    if (!paired()) return
    post("register", JSONObject().put("token", token))
  }

  /**
   * Waiting requests as `commands`, and the Worker's time as `as_of`. Disconnections go first, so
   * a disconnected assistant's work is never fetched.
   */
  fun fetch(): JSONObject {
    sendRevocations()
    val reply = post("fetch")
    // Settings shows it, but a phone that cannot note it must still apply the requests.
    reply.optJSONArray("commands")?.let { runCatching { noteActivity(it) } }
    return reply
  }

  /**
   * The Worker's time as `as_of`, for a list sent after a local change. Unlike [fetch] it takes
   * none of the assistants' waiting requests, so they stay withdrawable (#111). Disconnections
   * still go first.
   */
  fun time(): JSONObject {
    sendRevocations()
    return post("time")
  }

  fun acknowledge(result: JSONObject) {
    post("ack", result)
  }

  fun sync(snapshot: JSONObject) {
    post("sync", snapshot)
  }

  /** The Worker answered and said no. Sending the same thing again would not help. */
  class Refused : IOException("Pairing unavailable")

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
