package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.time.Instant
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

class DisconnectTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  private val leaving = Approval("Claude", "00000000-0000-0000-0000-000000000001")
  private val staying = Approval("Claude", "00000000-0000-0000-0000-000000000002")

  /** Each call the phone made, as its action and body. */
  private val calls = CopyOnWriteArrayList<Pair<String, String>>()
  @Volatile private var online = true
  @Volatile private var revokeStatus = 200
  private lateinit var phone: PairingClient

  @Before fun twoAssistants() {
    server.createContext("/phone/") { exchange ->
      val action = exchange.requestURI.path.removePrefix("/phone/")
      calls.add(action to exchange.requestBody.bufferedReader().readText())
      val status = when {
        !online -> 503
        action == "revoke" -> revokeStatus
        else -> 200
      }
      val reply = if (action == "fetch") """{"as_of":1,"commands":[]}""" else "{}"
      exchange.sendResponseHeaders(status, reply.length.toLong())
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

  private fun revocations() =
    calls.filter { it.first == "revoke" }.map { JSONObject(it.second).getString("grant_id") }

  @Test
  fun listsEachAssistantWithItsNameAndConnectionDate() {
    val before = Instant.now().minusSeconds(5)
    val assistants = phone.assistants()
    assertEquals(listOf(leaving.requestId, staying.requestId), assistants.map { it.grant }.sorted())
    assertTrue(assistants.all { it.name == "Claude" && !it.disconnectPending })
    assertTrue(assistants.all { !it.connectedAt.isBefore(before) })
  }

  @Test
  fun disconnectingOnlineRevokesOnlyThatAssistant() {
    assertTrue(phone.disconnect(leaving.requestId))
    assertEquals(listOf(leaving.requestId), revocations())
    assertFalse(phone.approved(leaving.requestId))
    assertTrue(phone.approved(staying.requestId))
    assertTrue(phone.paired())
    assertEquals(listOf(staying.requestId), phone.assistants().map { it.grant })
  }

  @Test
  fun disconnectingOfflineBlocksAtOnceAndShowsItAsPending() {
    online = false
    assertFalse(phone.disconnect(leaving.requestId))
    assertFalse(phone.approved(leaving.requestId))
    assertTrue(phone.approved(staying.requestId))
    val pending = phone.assistants().single { it.grant == leaving.requestId }
    assertTrue(pending.disconnectPending)
    assertEquals("Claude", pending.name)
    // A new client, as after the app restarts, still blocks it.
    assertFalse(client().approved(leaving.requestId))
  }

  @Test
  fun reconnectingSendsTheRevocationBeforeFetchingWork() {
    online = false
    phone.disconnect(leaving.requestId)
    calls.clear()
    online = true
    phone.fetch()
    assertEquals(listOf("revoke", "fetch"), calls.map { it.first })
    assertEquals(listOf(leaving.requestId), revocations())
    assertTrue(phone.assistants().none { it.grant == leaving.requestId })
    // Once the Worker has it, it is not sent again.
    calls.clear()
    phone.fetch()
    assertEquals(listOf("fetch"), calls.map { it.first })
  }

  @Test
  fun noWorkIsFetchedWhileTheRevocationCannotBeSent() {
    online = false
    phone.disconnect(leaving.requestId)
    calls.clear()
    assertThrows(IOException::class.java) { phone.fetch() }
    assertEquals(listOf("revoke"), calls.map { it.first })
    assertTrue(phone.assistants().single { it.grant == leaving.requestId }.disconnectPending)
  }

  @Test
  fun disconnectingTheLastAssistantOfflineStillSendsTheRevocation() {
    online = false
    phone.disconnect(staying.requestId)
    phone.disconnect(leaving.requestId)
    assertFalse(phone.paired())
    calls.clear()
    online = true
    phone.sendRevocations()
    assertEquals(setOf(leaving.requestId, staying.requestId), revocations().toSet())
    assertEquals(emptyList<Assistant>(), phone.assistants())
  }

  /**
   * The Worker never refuses a well-formed revocation, so a refusal comes from something in
   * between, such as a proxy or an edge, and says nothing about the grant (#126). Until the Worker
   * confirms, the assistant stays blocked here, shows as pending, and no work is fetched.
   */
  @Test
  fun aRefusedRevocationStaysPendingAndIsSentAgain() {
    revokeStatus = 403
    assertFalse(phone.disconnect(leaving.requestId))
    assertFalse(phone.approved(leaving.requestId))
    assertTrue(phone.assistants().single { it.grant == leaving.requestId }.disconnectPending)
    calls.clear()
    assertThrows(IOException::class.java) { phone.fetch() }
    assertEquals(listOf("revoke"), calls.map { it.first })
    revokeStatus = 200
    calls.clear()
    phone.fetch()
    assertEquals(listOf("revoke", "fetch"), calls.map { it.first })
    assertEquals(listOf(leaving.requestId), revocations())
    assertEquals(listOf(staying.requestId), phone.assistants().map { it.grant })
  }

  @Test
  fun pairingAgainMakesANewGrantAndLeavesTheOldOneBlocked() {
    phone.disconnect(leaving.requestId)
    val returning = Approval("Claude", "00000000-0000-0000-0000-000000000003")
    phone.decide(returning, true)
    assertTrue(phone.approved(returning.requestId))
    assertFalse(phone.approved(leaving.requestId))
  }

  @Test
  fun anInterruptedDisconnectionIsFinishedLater() {
    // The process died after the revocation was saved but before the approval was removed.
    File(folder.root, "approved-" + encoded()).resolve(leaving.requestId).exists().let(::assertTrue)
    val revoking = File(folder.root, "revoking-" + encoded()).apply { mkdirs() }
    File(revoking, leaving.requestId).writeText("Claude")
    assertFalse(phone.approved(leaving.requestId))
    assertTrue(phone.assistants().single { it.grant == leaving.requestId }.disconnectPending)
    phone.sendRevocations()
    assertEquals(listOf(leaving.requestId), revocations())
    assertEquals(listOf(staying.requestId), phone.assistants().map { it.grant })
  }

  private fun encoded() =
    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("https://alarm.example".toByteArray())
}
