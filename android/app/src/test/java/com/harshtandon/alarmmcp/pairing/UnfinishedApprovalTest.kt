package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * An assistant allowed on the phone is connected only once its browser step finishes, and one
 * whose browser step never finishes is not listed for ever (#110).
 */
class UnfinishedApprovalTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  private val first = Approval("Claude", "00000000-0000-0000-0000-000000000001")
  private val second = Approval("Claude", "00000000-0000-0000-0000-000000000002")

  /** What the Worker says about each approval. Unlisted ones are still waiting. */
  private val states = ConcurrentHashMap<String, String>()

  /** The approvals the phone asked about, one list per call. */
  private val asked = CopyOnWriteArrayList<List<String>>()
  @Volatile private var online = true

  @Before fun start() {
    server.createContext("/phone/") { exchange ->
      val action = exchange.requestURI.path.removePrefix("/phone/")
      val body = JSONObject(exchange.requestBody.bufferedReader().readText().ifEmpty { "{}" })
      val reply = when (action) {
        "approvals" -> {
          val ids = body.getJSONArray("grant_ids").let { list ->
            (0 until list.length()).map(list::getString)
          }
          asked.add(ids)
          JSONObject().put(
            "approvals",
            JSONObject().apply { ids.forEach { put(it, states[it] ?: "pending") } },
          )
        }
        "fetch" -> JSONObject().put("as_of", 1).put("commands", org.json.JSONArray())
        else -> JSONObject()
      }.toString()
      exchange.sendResponseHeaders(if (online) 200 else 503, reply.length.toLong())
      exchange.responseBody.use { it.write(reply.toByteArray()) }
    }
    server.start()
  }

  @After fun close() = server.stop(0)

  private fun client() =
    PairingClient("https://alarm.example", folder.root) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as
        HttpURLConnection
    }

  @Test
  fun anAllowedAssistantWaitsForTheBrowserUntilTheWorkerSaysItIsConnected() {
    client().decide(first, true)
    assertTrue(client().assistants().single().finishing)
    client().checkApprovals()
    assertTrue(client().assistants().single().finishing)
    states[first.requestId] = "connected"
    client().checkApprovals()
    val assistant = client().assistants().single()
    assertFalse(assistant.finishing)
    assertTrue(client().approved(first.requestId))
  }

  @Test
  fun anApprovalWhoseBrowserStepEndedIsRemovedAndTheOtherStays() {
    client().decide(first, true)
    client().decide(second, true)
    states[first.requestId] = "ended"
    states[second.requestId] = "connected"
    client().checkApprovals()
    assertEquals(listOf(listOf(first.requestId, second.requestId)), asked.map { it.sorted() })
    assertEquals(listOf(second.requestId), client().assistants().map { it.grant })
    assertFalse(client().approved(first.requestId))
    assertTrue(client().paired())
    states[second.requestId] = "ended"
    client().checkApprovals()
    assertEquals(emptyList<Assistant>(), client().assistants())
    assertFalse(client().paired())
  }

  @Test
  fun approvalsBeingDisconnectedAreNotAskedAbout() {
    client().decide(first, true)
    client().decide(second, true)
    online = false
    assertFalse(client().disconnect(first.requestId))
    online = true
    asked.clear()
    client().checkApprovals()
    assertEquals(listOf(listOf(second.requestId)), asked)
    assertTrue(client().assistants().single { it.grant == first.requestId }.disconnectPending)
  }

  @Test
  fun nothingChangesWhenTheWorkerCannotBeReached() {
    client().decide(first, true)
    states[first.requestId] = "ended"
    online = false
    assertThrows(IOException::class.java) { client().checkApprovals() }
    assertTrue(client().approved(first.requestId))
    assertTrue(client().assistants().single().finishing)
  }

  @Test
  fun aPhoneWithNoApprovalsAsksNothing() {
    client().checkApprovals()
    assertEquals(emptyList<List<String>>(), asked)
  }
}
