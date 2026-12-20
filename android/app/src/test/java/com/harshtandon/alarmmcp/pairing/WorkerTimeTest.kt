package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The list the phone shares after a local change carries the Worker's time, taken without
 * fetching the assistants' waiting requests, so they stay withdrawable (#111).
 */
class WorkerTimeTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  private val leaving = Approval("Claude", "00000000-0000-0000-0000-000000000001")
  private val staying = Approval("Claude", "00000000-0000-0000-0000-000000000002")

  /** Each action the phone called, in order. */
  private val calls = CopyOnWriteArrayList<String>()
  @Volatile private var online = true
  private lateinit var phone: PairingClient

  @Before fun twoAssistants() {
    server.createContext("/phone/") { exchange ->
      val action = exchange.requestURI.path.removePrefix("/phone/")
      exchange.requestBody.readBytes()
      calls.add(action)
      val reply =
        when (action) {
          "time" -> """{"as_of":1797501360000}"""
          // A waiting request the phone must not be handed for a list.
          "fetch" ->
            JSONObject()
              .put("as_of", 1)
              .put(
                "commands",
                JSONArray().put(
                  JSONObject()
                    .put("grant_id", staying.requestId)
                    .put("request_id", "r1")
                    .put("operation", "set_alarm"),
                ),
              )
              .toString()
          else -> "{}"
        }
      exchange.sendResponseHeaders(if (online) 200 else 503, reply.length.toLong())
      exchange.responseBody.use { it.write(reply.toByteArray()) }
    }
    server.start()
    phone = client()
    phone.decide(leaving, true)
    phone.decide(staying, true)
    calls.clear()
  }

  @After fun close() = server.stop(0)

  private fun client() =
    PairingClient("https://alarm.example", folder.root) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as
        HttpURLConnection
    }

  @Test
  fun theWorkersTimeComesWithoutFetchingWaitingRequests() {
    assertEquals(1797501360000L, phone.time().getLong("as_of"))
    assertEquals(listOf("time"), calls)
    // Nothing was handed over, so Settings shows no new activity.
    assertNull(phone.assistants().single { it.grant == staying.requestId }.lastActivity)
  }

  @Test
  fun aWaitingDisconnectionIsSentBeforeAskingForTheTime() {
    online = false
    phone.disconnect(leaving.requestId)
    calls.clear()
    online = true
    phone.time()
    assertEquals(listOf("revoke", "time"), calls)
  }

  @Test
  fun anUnreachableWorkerIsAnError() {
    online = false
    assertThrows(IOException::class.java) { phone.time() }
  }
}
