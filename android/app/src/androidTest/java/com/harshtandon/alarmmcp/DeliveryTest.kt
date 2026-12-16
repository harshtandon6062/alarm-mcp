package com.harshtandon.alarmmcp

import android.app.AlarmManager
import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class DeliveryTest {
  @get:Rule val compose = createAndroidComposeRule<MainActivity>()
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context = instrumentation.targetContext

  @Test
  fun aWakeUpSchedulesOneAlarmAndConfirmsItToClaude() {
    assumeTrue(InstrumentationRegistry.getArguments().getString("localWorker") == "true")
    UiDevice.getInstance(instrumentation)
      .executeShellCommand("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    driver("enter", phone.start())
    phone.decide(checkNotNull(phone.pending()), true)
    phone.register("local-test")
    val signal = JSONObject(driver("set"))
    repeat(2) {
      val wake = Intent("com.google.android.c2dm.intent.RECEIVE")
        .setPackage(context.packageName)
        .putExtra("sync", signal.getString("sync"))
      context.sendBroadcast(wake)
    }
    val result = JSONObject(driver("result"))
    assertEquals("confirmed", result.getString("status"))
    val clock = context.getSystemService(AlarmManager::class.java)
    assertEquals(Instant.parse("2099-01-15T01:30:00Z").toEpochMilli(), clock.nextAlarmClock?.triggerTime)
    compose.waitUntil(5000) { compose.onAllNodesWithText("Airport").fetchSemanticsNodes().size == 1 }
  }

  private fun driver(action: String, body: String = ""): String {
    val connection = URL("${BuildConfig.WORKER_ORIGIN}/test/$action").openConnection() as HttpURLConnection
    connection.connectTimeout = 5000
    connection.readTimeout = 15000
    connection.doOutput = true
    connection.outputStream.use { it.write(body.toByteArray()) }
    return connection.inputStream.bufferedReader().use { it.readText() }
  }
}
