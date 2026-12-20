package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The phone shows the code the Worker picked and never chooses one itself (#109). */
class PairingCodeTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  private val sent = mutableListOf<String>()

  /** What the Worker answers to /phone/start in the next test. */
  private var reply = JSONObject()

  private lateinit var phone: PairingClient

  @Before fun worker() {
    server.createContext("/phone/start") { exchange ->
      sent += exchange.requestBody.bufferedReader().readText()
      val body = reply.toString().toByteArray()
      exchange.sendResponseHeaders(200, body.size.toLong())
      exchange.responseBody.use { it.write(body) }
    }
    server.start()
    phone = PairingClient("https://alarm.example", folder.root) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as HttpURLConnection
    }
  }

  @After fun close() = server.stop(0)

  private fun answer(code: Any) {
    reply = JSONObject().put("status", "waiting").put("code", code)
      .put("expires_at", System.currentTimeMillis() + 300_000)
  }

  @Test
  fun showsTheCodeTheWorkerPicked() {
    answer("048213")
    assertEquals("048213", phone.start())
    assertEquals(1, sent.size)
    assertFalse("The phone sends no code of its own", JSONObject(sent.single()).has("code"))
  }

  @Test
  fun neverShowsAMalformedCode() {
    for (code in listOf("48213", "0482131", "04821a", 48213)) {
      answer(code)
      assertThrows(IOException::class.java) { phone.start() }
    }
  }
}
