package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The last time each assistant's request reached this phone, shown in Settings (#23). */
class AssistantActivityTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  private val busy = Approval("Claude", "00000000-0000-0000-0000-000000000001")
  private val quiet = Approval("Claude", "00000000-0000-0000-0000-000000000002")
  private val stranger = "00000000-0000-0000-0000-000000000009"

  /** What the Worker hands the phone on the next fetch. */
  @Volatile private var waiting = JSONArray()
  @Volatile private var now = Instant.parse("2026-12-18T09:00:00Z")

  @Before fun twoAssistants() {
    server.createContext("/phone/") { exchange ->
      val action = exchange.requestURI.path.removePrefix("/phone/")
      exchange.requestBody.readBytes()
      val reply =
        if (action == "fetch") JSONObject().put("as_of", 1).put("commands", waiting).toString()
        else "{}"
      exchange.sendResponseHeaders(200, reply.length.toLong())
      exchange.responseBody.use { it.write(reply.toByteArray()) }
    }
    server.start()
    client().decide(busy, true)
    client().decide(quiet, true)
  }

  @After fun close() = server.stop(0)

  private fun client() =
    PairingClient("https://alarm.example", folder.root, now = { now }) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as
        HttpURLConnection
    }

  private fun request(grant: String, id: String) =
    JSONObject().put("grant_id", grant).put("request_id", id).put("operation", "set_alarm")

  private fun lastActivity(grant: String) =
    client().assistants().single { it.grant == grant }.lastActivity

  @Test
  fun anAssistantHasNoActivityUntilItsFirstRequestArrives() {
    client().fetch()
    assertNull(lastActivity(busy.requestId))
    assertNull(lastActivity(quiet.requestId))
  }

  @Test
  fun aRequestThatReachesThePhoneBecomesOnlyItsOwnAssistantsLastActivity() {
    waiting = JSONArray().put(request(busy.requestId, "10000000-0000-0000-0000-000000000001"))
    client().fetch()
    // Read by a new client, as after the app restarts.
    assertEquals(Instant.parse("2026-12-18T09:00:00Z"), lastActivity(busy.requestId))
    assertNull(lastActivity(quiet.requestId))
  }

  @Test
  fun theSameWaitingRequestFetchedAgainDoesNotMoveTheLastActivity() {
    waiting = JSONArray().put(request(busy.requestId, "10000000-0000-0000-0000-000000000001"))
    client().fetch()
    now = Instant.parse("2026-12-18T09:05:00Z")
    client().fetch()
    assertEquals(Instant.parse("2026-12-18T09:00:00Z"), lastActivity(busy.requestId))
    waiting.put(request(busy.requestId, "10000000-0000-0000-0000-000000000002"))
    now = Instant.parse("2026-12-18T09:10:00Z")
    client().fetch()
    assertEquals(Instant.parse("2026-12-18T09:10:00Z"), lastActivity(busy.requestId))
  }

  @Test
  fun requestsFromADisconnectedOrUnknownAssistantRecordNothing() {
    client().disconnect(quiet.requestId)
    waiting = JSONArray()
      .put(request(quiet.requestId, "10000000-0000-0000-0000-000000000003"))
      .put(request(stranger, "10000000-0000-0000-0000-000000000004"))
    client().fetch()
    assertEquals(listOf(busy.requestId), client().assistants().map { it.grant })
    assertNull(lastActivity(busy.requestId))
    client().decide(Approval("Claude", stranger), true)
    assertNull(lastActivity(stranger))
  }
}
