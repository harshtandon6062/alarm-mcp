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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class DeliveryTest {
  @get:Rule val compose = createAndroidComposeRule<MainActivity>()
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context = instrumentation.targetContext

  private val clock = context.getSystemService(AlarmManager::class.java)
  private val local = InstrumentationRegistry.getArguments().getString("localWorker") == "true"

  @Test
  fun aWakeUpSchedulesOneAlarmAndConfirmsItToClaude() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    val signal = driver("set")
    repeat(2) { wake(signal) }
    assertEquals("confirmed", JSONObject(driver("result")).getString("status"))
    assertEquals(Instant.parse("2099-01-15T01:30:00Z").toEpochMilli(), clock.nextAlarmClock?.triggerTime)
    compose.waitUntil(5000) { airportAlarms() == 1 }
  }

  /** Force-stop the app after this, then run [afterRestartARetryRepeatsTheConfirmationWithoutANewAlarm]. */
  @Test
  fun anAlarmIsRemovedAfterItsConfirmationIsLost() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    wake(driver("set", "drop"))
    compose.waitUntil(10_000) { airportAlarms() == 1 }
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    alarms.dismiss(alarms.current.value.map { it.id }.toSet())
    compose.waitUntil(5000) { airportAlarms() == 0 }
    assertEquals("queued", driver("restart"))
  }

  @Test
  fun afterRestartARetryRepeatsTheConfirmationWithoutANewAlarm() {
    assumeTrue(local)
    // Opening the app fetches once. This wake-up brings a late copy of the same request.
    wake("""{"sync":"1"}""")
    awaitRecovery("confirmed")
    assertEquals(0, airportAlarms())
    // The force stop cleared Android's own schedule, so anything here would be a second alarm.
    assertNull(clock.nextAlarmClock)
  }

  @Test
  fun aLostConfirmationIsSentAgainWithoutReceivingTheRequestAgain() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    val signal = driver("set", "drop")
    wake(signal)
    compose.waitUntil(10_000) { airportAlarms() == 1 }
    driver("restart", "withhold")
    wake(signal)
    awaitRecovery("confirmed")
    assertEquals(1, airportAlarms())
  }

  /** Expects exact alarm access to start denied. Claude was told the request failed. */
  @Test
  fun aFailedRequestStaysFailedAfterThePersonAllowsExactAlarms() {
    assumeTrue(local)
    check(!clock.canScheduleExactAlarms()) { "Exact alarm access must start denied" }
    pair()
    val signal = driver("set", "drop")
    wake(signal)
    assertEquals("queued", driver("restart"))
    allowExactAlarms()
    compose.waitUntil(5000) { clock.canScheduleExactAlarms() }
    repeat(2) { wake(signal) }
    awaitRecovery("failed")
    assertEquals(0, airportAlarms())
    assertNull(clock.nextAlarmClock)
  }

  @Test
  fun claudeReadsThePhonesCurrentAlarmsAndTheirAuthors() {
    assumeTrue(local)
    allowExactAlarms()
    compose.waitUntil(5000) { clock.canScheduleExactAlarms() }
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    val manual = Instant.parse("2099-01-14T01:30:00Z")
    val start = Instant.now()
    alarms.save(manual)
    pair()
    wake(driver("set"))
    assertEquals("confirmed", JSONObject(driver("result")).getString("status"))

    val (first, second) = awaitList(2)
    val end = Instant.now()
    assertEquals(manual.toString(), first.getString("scheduled_at"))
    assertFalse(first.has("label"))
    assertEquals("2099-01-15T01:30:00Z", second.getString("scheduled_at"))
    assertEquals("Airport", second.getString("label"))
    val assistant = second.getString("created_by")
    assertNotEquals("user", assistant)
    for ((alarm, author) in listOf(first to "user", second to assistant)) {
      assertEquals(1, alarm.getInt("revision"))
      assertTrue(alarm.getBoolean("enabled"))
      assertEquals(author, alarm.getString("created_by"))
      assertEquals(author, alarm.getString("last_modified_by"))
      assertEquals(author, alarm.getString("last_time_changed_by"))
      assertTrue(Instant.parse(alarm.getString("last_modified_at")) in start..end)
    }
  }

  @Test
  fun anAlarmRemovedWhileTheWorkerIsUnreachableLeavesClaudesListLater() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    wake(driver("set"))
    assertEquals("confirmed", JSONObject(driver("result")).getString("status"))
    awaitList(1)
    driver("offline", "true")
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    alarms.dismiss(alarms.current.value.map { it.id }.toSet())
    compose.waitUntil(5000) { airportAlarms() == 0 }
    assertEquals(1, currentList().getJSONArray("alarms").length())

    driver("offline", "false")
    // No wake-up or app open: the phone sends the change itself once it can.
    awaitList(0, timeoutMillis = 90_000)
  }

  private fun currentList() = JSONObject(driver("list"))

  private fun awaitList(size: Int, timeoutMillis: Long = 10_000): List<JSONObject> {
    var list = JSONObject()
    compose.waitUntil(timeoutMillis) {
      list = currentList()
      list.optJSONArray("alarms")?.length() == size && !list.has("warning")
    }
    val alarms = list.getJSONArray("alarms")
    return (0 until alarms.length()).map(alarms::getJSONObject)
  }

  private fun airportAlarms() = compose.onAllNodesWithText("Airport").fetchSemanticsNodes().size

  private fun allowExactAlarms() {
    UiDevice.getInstance(instrumentation)
      .executeShellCommand("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
  }

  private fun pair() {
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    driver("enter", phone.start())
    phone.decide(checkNotNull(phone.pending()), true)
    phone.register("local-test")
  }

  private fun wake(signal: String) {
    context.sendBroadcast(
      Intent("com.google.android.c2dm.intent.RECEIVE")
        .setPackage(context.packageName)
        .putExtra("sync", JSONObject(signal).getString("sync"))
    )
  }

  /** The driver answers once the phone has sent the lost acknowledgement again, twice. */
  private fun awaitRecovery(status: String) {
    var outcome = "waiting"
    compose.waitUntil(20_000) {
      outcome = driver("recovered")
      outcome != "waiting"
    }
    assertEquals(status, outcome)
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
