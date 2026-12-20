package com.harshtandon.alarmmcp.pairing

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

/**
 * Answers like worker/src/connection.js at the debug Worker origin. Needs port 8787 free on the
 * device, so remove any `adb reverse` first.
 */
internal class StubWorker : AutoCloseable {
  /** Every code this Worker has given the phone, oldest first. */
  val codes = CopyOnWriteArrayList<String>()

  /** What the person decided on the phone. */
  val decisions = CopyOnWriteArrayList<String>()

  /** Whether the person has entered the latest code in Claude. */
  @Volatile var codeEntered = false

  // The local delivery driver also returns 503 when Allow never reaches the Worker.
  @Volatile var dropAllow = false
  @Volatile var loseAllowReply = false

  private val server = ServerSocket(8787, 50, InetAddress.getByName("127.0.0.1"))

  init {
    thread(isDaemon = true) {
      try {
        while (true) server.accept().use(::answer)
      } catch (_: SocketException) {
        // Closed by the test.
      }
    }
  }

  override fun close() = server.close()

  private fun answer(socket: Socket) {
    val input = socket.getInputStream().bufferedReader()
    val path = input.readLine().split(" ")[1]
    var length = 0
    while (true) {
      val header = input.readLine()
      if (header.isEmpty()) break
      if (header.startsWith("Content-Length:", ignoreCase = true)) {
        length = header.substringAfter(":").trim().toInt()
      }
    }
    val body = CharArray(length)
    var read = 0
    while (read < length) read += input.read(body, read, length - read)
    val json = JSONObject(String(body))
    if (path == "/phone/allow" && (dropAllow || loseAllowReply)) {
      if (loseAllowReply) decide(json, "approved")
      socket.getOutputStream().write(
        "HTTP/1.1 503 Unavailable\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray()
      )
      return
    }
    val reply = reply(path, json).toString()
    socket.getOutputStream().apply {
      write(
        ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n" +
            "Content-Length: ${reply.length}\r\n\r\n$reply")
          .toByteArray()
      )
      flush()
    }
  }

  private fun reply(path: String, body: JSONObject): JSONObject =
    when (path) {
      "/phone/start" -> {
        // Like the Worker, pick the digits, and never repeat the code being replaced.
        val code = generateSequence { Random.nextInt(1_000_000).toString().padStart(6, '0') }
          .first { it != codes.lastOrNull() }
        codes += code
        codeEntered = false
        JSONObject().put("status", "waiting").put("code", code)
          .put("expires_at", System.currentTimeMillis() + 300_000)
      }
      "/phone/status" ->
        JSONObject()
          .put("status", if (codeEntered) "pending" else "waiting")
          .put("request_id", if (codeEntered) REQUEST_ID else JSONObject.NULL)
          .put("assistant", "Claude")
      "/phone/allow" -> decide(body, "approved")
      "/phone/cancel" -> decide(body, "cancelled")
      // Approval makes the app fetch pending requests in the background.
      "/phone/fetch" -> JSONObject().put("commands", JSONArray())
      // A connected phone shares its alarm list.
      "/phone/time" -> JSONObject().put("as_of", System.currentTimeMillis())
      "/phone/sync" -> JSONObject().put("status", "received")
      "/phone/register" -> JSONObject().put("status", "registered")
      // The stub has no browser step, so an allowed request counts as connected (#110).
      "/phone/approvals" -> JSONObject().put(
        "approvals",
        JSONObject().apply {
          val ids = body.getJSONArray("grant_ids")
          for (index in 0 until ids.length()) {
            val id = ids.getString(index)
            put(id, if (id == REQUEST_ID && "approved" in decisions) "connected" else "ended")
          }
        },
      )
      else -> error("Unexpected request to $path")
    }

  private fun decide(body: JSONObject, status: String): JSONObject {
    check(body.getString("request_id") == REQUEST_ID)
    decisions += status
    return JSONObject().put("status", status)
  }

  private companion object {
    const val REQUEST_ID = "6f1c2f0e-0d8c-4c54-9a55-2d2f0f7f8f10"
  }
}
