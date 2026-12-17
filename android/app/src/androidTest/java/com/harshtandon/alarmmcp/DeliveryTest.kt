package com.harshtandon.alarmmcp

import android.app.AlarmManager
import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.harshtandon.alarmmcp.delivery.DeliveryWorker
import com.harshtandon.alarmmcp.delivery.FINISH
import com.harshtandon.alarmmcp.delivery.fetchCommands
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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

  @Test
  fun cancellingAfterAllowNeverReachedTheWorkerClearsLocalApproval() {
    assumeTrue(local)
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    driver("drop-allow-request", phone.start())
    val request = checkNotNull(phone.pending())
    try {
      phone.decide(request, true)
      fail("Expected Allow to fail before reaching the Worker")
    } catch (_: IOException) {
      assertTrue(phone.approved(request.requestId))
    }
    phone.decide(request, false)
    val reopened = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    assertFalse(reopened.approved(request.requestId))
    assertFalse(reopened.paired())
  }

  @Test
  fun workManagerRegistersAfterAnInterruptedAllow() {
    assumeTrue(local)
    allowExactAlarms()
    val work = WorkManager.getInstance(context)
    // Let the activity's initial contact finish while the installation is unpaired.
    compose.waitUntil(10_000) {
      val jobs = work.getWorkInfosByTag(DeliveryWorker::class.java.name).get(2, TimeUnit.SECONDS)
      jobs.isNotEmpty() && jobs.all { it.state.isFinished }
    }
    val app = context.applicationContext as AgentAlarmApplication
    val original = app.pushToken
    val attempts = AtomicInteger()
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    driver("drop-allow-request", phone.start())
    val approval = checkNotNull(phone.pending())
    assertThrows(IOException::class.java) { phone.decide(approval, true) }
    try {
      app.pushToken = {
        attempts.incrementAndGet()
        "local-test"
      }
      val started = System.nanoTime()
      fetchCommands(context, register = true)
      fun state() = work.getWorkInfosForUniqueWork(FINISH).get(2, TimeUnit.SECONDS)
        .singleOrNull()?.state
      // Registration and fetch both receive 401 until the Worker knows about Allow.
      compose.waitUntil(10_000) { state() == WorkInfo.State.ENQUEUED }
      assertEquals(1, attempts.get())
      phone.decide(approval, true)
      // No fresh contact or push. The original retry must register the token.
      compose.waitUntil(65_000) { state() == WorkInfo.State.SUCCEEDED }
      assertTrue(System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(30))
      assertEquals(2, attempts.get())
      wake(driver("set"))
      assertEquals("confirmed", JSONObject(driver("result")).getString("status"))
      compose.waitUntil(5000) { airportAlarms() == 1 }
    } finally {
      app.pushToken = original
    }
  }

  @Test
  fun lostAllowReplyPreservesOnlyTheOwnersDecision() {
    assumeTrue(local)
    val phone = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    driver("enter", phone.start())
    val cancelled = checkNotNull(phone.pending())
    phone.decide(cancelled, false)
    assertFalse(phone.paired())

    driver("lose-allow", phone.start())
    val request = checkNotNull(phone.pending())
    assertFalse(phone.approved(request.requestId))
    try {
      phone.decide(request, true)
      fail("Expected Allow reply to be lost")
    } catch (_: IOException) {
      // The browser can finish OAuth even though the phone got no confirmation.
    }
    val reopened = PairingClient(BuildConfig.WORKER_ORIGIN, context.noBackupFilesDir)
    assertTrue(reopened.approved(request.requestId))
    assertFalse(reopened.approved(cancelled.requestId))
    reopened.decide(request, true)
    reopened.register("local-test")
  }

  @Test
  fun aLostFirstReceiptDoesNotBlockTheSecondAlarm() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    val signal = driver("set", "batch")
    wake(signal)
    compose.waitUntil(8000) { airportAlarms() == 2 }
    assertEquals("queued", driver("batch"))
    wake(signal)
    awaitRecovery("confirmed")
    assertEquals(2, airportAlarms())
  }

  /** Force-stop after [lostAllowReplyPreservesOnlyTheOwnersDecision], leaving the driver running. */
  @Test
  fun afterLostAllowAndRestartClaudeCanSetAnAlarm() {
    assumeTrue(local)
    allowExactAlarms()
    wake(driver("set"))
    assertEquals("confirmed", JSONObject(driver("result")).getString("status"))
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

  @Test
  fun aConfirmationThatCannotBeSentIsRetriedWithoutAnotherWakeUp() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    val signal = driver("set", "drop")
    wake(signal)
    compose.waitUntil(10_000) { airportAlarms() == 1 }
    driver("restart", "withhold and fail once")
    // This contact fails to send the confirmation, then fetches successfully.
    wake(signal)
    // Android waits at least 30 seconds before the second try.
    awaitRecovery("confirmed", 120_000)
    assertEquals(1, airportAlarms())
  }

  @Test
  fun aLostConfirmationDoesNotHoldUpOtherRequests() {
    assumeTrue(local)
    allowExactAlarms()
    pair()
    wake(driver("set", "two"))
    compose.waitUntil(10_000) { airportAlarms() == 1 && alarms("Station") == 1 }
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

  private fun airportAlarms() = alarms("Airport")

  private fun alarms(label: String) = compose.onAllNodesWithText(label).fetchSemanticsNodes().size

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
  private fun awaitRecovery(status: String, timeout: Long = 20_000) {
    var outcome = "waiting"
    compose.waitUntil(timeout) {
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
