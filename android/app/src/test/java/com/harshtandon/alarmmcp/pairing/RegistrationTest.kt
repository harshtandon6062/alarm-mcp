package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RegistrationTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  private val approval = Approval("Claude", "00000000-0000-0000-0000-000000000001")
  private val tokens = mutableListOf<String>()
  private lateinit var phone: PairingClient

  @Before fun partialAllow() {
    server.createContext("/phone/") { exchange ->
      val body = exchange.requestBody.bufferedReader().readText()
      val status = when (exchange.requestURI.path) {
        "/phone/allow" -> 500
        "/phone/cancel" -> 200
        "/phone/register" -> {
          tokens.add(body)
          if (tokens.size == 1) 401 else 200
        }
        else -> 401
      }
      exchange.sendResponseHeaders(status, 2)
      exchange.responseBody.use { it.write("{}".toByteArray()) }
    }
    server.start()
    phone = PairingClient("https://alarm.example", folder.root) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as HttpURLConnection
    }
    assertThrows(IOException::class.java) { phone.decide(approval, true) }
    assertTrue(phone.paired())
  }

  @After fun close() = server.stop(0)

  @Test
  fun registrationCanRetryWhileAllowIsBeingRepaired() {
    val failure = assertThrows(IOException::class.java) { phone.register("device") }
    assertFalse("A 401 during Allow is temporary", failure is PairingClient.Refused)
    phone.register("device")
    assertEquals(2, tokens.size)
    assertEquals(tokens.first(), tokens.last())
  }

  @Test
  fun cancellationWhileWaitingForTheTokenStopsRegistration() {
    assertThrows(IOException::class.java) { phone.register("device") }
    phone.decide(approval, false)
    assertFalse(phone.paired())
    phone.register("replacement")
    assertEquals(1, tokens.size)
  }
}
