package com.harshtandon.alarmmcp.pairing

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RegistrationTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  @After fun close() = server.stop(0)

  @Test
  fun registrationCanRetryWhileAllowIsBeingRepaired() {
    val tokens = mutableListOf<String>()
    server.createContext("/phone/register") { exchange ->
      tokens.add(exchange.requestBody.bufferedReader().readText())
      exchange.sendResponseHeaders(if (tokens.size == 1) 401 else 200, 2)
      exchange.responseBody.use { it.write("{}".toByteArray()) }
    }
    server.start()
    val phone = PairingClient("https://alarm.example", folder.root) { url ->
      URL("http://127.0.0.1:${server.address.port}${url.path}").openConnection() as HttpURLConnection
    }
    val failure = assertThrows(IOException::class.java) { phone.register("device") }
    assertFalse("A 401 during Allow is temporary", failure is PairingClient.Refused)
    phone.register("device")
    assertEquals(2, tokens.size)
    assertEquals(tokens.first(), tokens.last())
  }
}
