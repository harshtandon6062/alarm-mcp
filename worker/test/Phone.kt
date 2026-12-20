package com.harshtandon.alarmmcp.pairing

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONObject

// Standalone JVM smoke test against wrangler dev. Never follow the external redirect.
fun main() {
  System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
  val origin = "http://127.0.0.1:8787"
  val directory = java.nio.file.Files.createTempDirectory("pairing").toFile()
  try {
    val phone = PairingClient(origin, directory)
    val code = phone.start()
    check(code.matches(Regex("[0-9]{6}")))
    val callback = "https://claude.ai/api/mcp/auth_callback"
    fun request(
      path: String,
      body: String? = null,
      type: String = "application/x-www-form-urlencoded",
      bearer: String? = null
    ): HttpURLConnection {
      val connection = URL(origin + path).openConnection() as HttpURLConnection
      connection.instanceFollowRedirects = false
      connection.connectTimeout = 5000
      connection.readTimeout = 5000
      if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", type)
        connection.setRequestProperty("Origin", origin)
        connection.outputStream.use { it.write(body.toByteArray()) }
      }
      return connection
    }
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    fun HttpURLConnection.json() = JSONObject(inputStream.bufferedReader().use { it.readText() })
    val registration = request(
      "/register",
      """{"redirect_uris":["$callback"],"token_endpoint_auth_method":"none","grant_types":["authorization_code","refresh_token"]}""",
      "application/json"
    )
    val id = registration.json().getString("client_id")
    val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(
      ByteArray(32).also(SecureRandom()::nextBytes)
    )
    val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
      MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
    )
    val page = request(
      "/authorize?client_id=$id&response_type=code&code_challenge_method=S256" +
        "&code_challenge=$challenge&redirect_uri=${encode(callback)}"
    )
    val html = page.inputStream.bufferedReader().use { it.readText() }
    val flow = html.substringAfter("name=\"flow\" value=\"").substringBefore('"')
    check(request("/pair", "flow=$flow&code=$code").responseCode == 200)
    val reopened = PairingClient(origin, directory)
    val pending = checkNotNull(reopened.pending())
    check(pending.assistant == "Claude")
    reopened.decide(pending, allow = true)
    val redirect = request("/finish", "flow=$flow")
    check(redirect.responseCode == 303)
    val location = redirect.getHeaderField("Location")
    check(location.startsWith("$callback?"))
    val authCode = URLDecoder.decode(location.substringAfter("code=").substringBefore('&'), "UTF-8")
    val token = request(
      "/token", "client_id=$id&grant_type=authorization_code&code=${encode(authCode)}" +
        "&code_verifier=$verifier&redirect_uri=${encode(callback)}"
    ).json()
    val renewed = request(
      "/token", "client_id=$id&grant_type=refresh_token&refresh_token=" +
        encode(token.getString("refresh_token"))
    ).json()
    fun initialize(credentials: JSONObject): HttpURLConnection = request(
      "/mcp",
      """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"local","version":"1"}}}""",
      "application/json",
      credentials.getString("access_token")
    )
    for (credentials in listOf(token, renewed)) {
      val result = initialize(credentials).json().getJSONObject("result")
      check(result.getJSONObject("serverInfo").getString("name") == "Agent Alarm")
      // Assistants are not told the phone's identifiers (#112).
      check(!result.has("_meta"))
    }
    // The renewed token still belongs to the grant this phone allowed.
    check(reopened.disconnect(pending.requestId))
    check(initialize(renewed).responseCode == 401)
    println("Phone approval, MCP initialization, renewal and disconnection passed")
  } finally {
    directory.deleteRecursively()
  }
}
