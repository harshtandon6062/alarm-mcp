package com.harshtandon.alarmmcp

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.AlarmScheduler
import com.harshtandon.alarmmcp.alarm.AlarmStore
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.alarm.ReceiptStore
import com.harshtandon.alarmmcp.alarm.RecentStore
import com.harshtandon.alarmmcp.ringing.AlarmReceiver
import com.harshtandon.alarmmcp.ringing.RingingService
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Observable behaviour of a local alarm on an emulator or phone with no account and no network
 * requirement. Expects an en-US device locale for date entry.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LocalAlarmTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
  private val keyguardManager = context.getSystemService(KeyguardManager::class.java)
  private val alarmManager = context.getSystemService(AlarmManager::class.java)

  @Test
  fun savingAFutureDateAndTimeSchedulesTheAlarmWithoutSigningIn() {
    allowExactAlarms()
    allowNotifications()
    val date = LocalDate.now().plusDays(2)

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    chooseDate(date)
    chooseTime(LocalTime.of(7, 30))
    composeRule.onNodeWithText("Save").performClick()

    composeRule.waitForIdle()
    composeRule.onAllNodesWithText("7:30", substring = true).fetchSemanticsNodes().let {
      check(it.isNotEmpty()) { "Saved alarm time is not shown" }
    }
    val expected = date.atTime(LocalTime.of(7, 30)).atZone(ZoneId.systemDefault()).toInstant()
    assertEquals(expected.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
  }

  @Test
  fun aTimeThatHasPassedIsNotSaved() {
    allowExactAlarms()

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    chooseDate(LocalDate.now())
    chooseTime(LocalTime.MIDNIGHT)
    composeRule.onNodeWithText("Save").performClick()

    composeRule.onNodeWithText("Choose a time in the future.").assertExists()
    assertNull(alarmManager.nextAlarmClock)
  }

  /**
   * Runs first by name. Android denies exact alarms to a fresh install, the other tests allow them,
   * and withdrawing access kills the app along with its test.
   */
  @Test
  fun aFreshInstallCannotSaveUntilThePersonAllowsExactAlarms() {
    assumeTrue(Build.VERSION.SDK_INT >= 33)
    allowNotifications()
    check(!alarmManager.canScheduleExactAlarms()) { "Exact alarm access must start denied" }

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    composeRule.onNodeWithText("Save").performClick()

    composeRule.onNodeWithText("New alarm").assertExists()
    assertNull(alarmManager.nextAlarmClock)

    composeRule.onNodeWithText("Allow exact alarms").performClick()
    checkNotNull(device.wait(Until.findObject(By.pkg("com.android.settings")), 10_000)) {
      "Android settings did not open"
    }
    checkNotNull(device.wait(Until.findObject(By.checkable(true)), 10_000)).click()
    device.wait(Until.findObject(By.checked(true)), 10_000)
    device.pressBack()

    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("Allow exact alarms").fetchSemanticsNodes().isEmpty()
    }
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("New alarm").assertDoesNotExist()
    assertNotNull(alarmManager.nextAlarmClock)
  }

  @Test
  fun anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart() {
    allowExactAlarms()
    val directory = Files.createTempDirectory(context.cacheDir.toPath(), "restart").toFile()
    val app = context.applicationContext as AgentAlarmApplication
    val original = appsAlarms.get(app)
    try {
      val due = Alarm("due", Instant.now())
      val pending = Alarm("pending", due.scheduledAt.plusSeconds(120), requestId = "r1")
      AlarmStore(directory).write(listOf(due), listOf(pending))
      val scheduler = object : AlarmScheduler {
        override fun canScheduleExactAlarms() = true
        override fun schedule(alarm: Alarm) {
          throw IllegalStateException("Limit reached")
        }
        override fun scheduleSkip(alarm: Alarm) = Unit
        override fun cancel(id: String) = Unit
      }
      // Android can start a fresh process directly in the broadcast receiver. The receiver then
      // creates the app's alarm list, which the ringing service reads too (#129).
      val receiver = AlarmReceiver {
        Alarms(AlarmStore(directory), RecentStore(directory), scheduler, ReceiptStore(directory))
          .also(::useAsTheAppsAlarms)
      }
      receiver.onReceive(context, Intent().putExtra(AlarmReceiver.EXTRA_ALARM_ID, due.id))
      waitUntil("the saved alarm plays despite the failed retry") { alarmSoundIsPlaying() }
    } finally {
      context.stopService(Intent(context, RingingService::class.java))
      appsAlarms.set(app, original)
      directory.deleteRecursively()
    }
    waitUntil("the alarm sound stops") { !alarmSoundIsPlaying() }
  }

  @Test
  fun anAlarmRingsAtItsTimeOnALockedPhone() {
    allowNotifications()
    val ringsAt = saveAlarmForTheNextMinuteOrTwo()
    lockPhone()
    assertFalse("Sound played before the alarm was due", alarmSoundIsPlaying())

    waitForRingingScreen(ringsAt)

    val rangAt = Instant.now()
    assertFalse("Rang at $rangAt, before $ringsAt", rangAt.isBefore(ringsAt))
    assertTrue("Rang at $rangAt, late for $ringsAt", rangAt.isBefore(ringsAt.plusSeconds(15)))
    assertTrue("The phone must stay locked", keyguardManager.isDeviceLocked)
    assertTrue("The screen must turn on", device.isScreenOn)
    waitUntil("the alarm sound plays") { alarmSoundIsPlaying() }
    waitUntil("the phone vibrates") { phoneIsVibrating() }
  }

  @Test
  fun dismissingOnTheLockedPhoneStopsSoundAndVibrationAndRemovesTheAlarm() {
    allowNotifications()
    val ringsAt = saveAlarmForTheNextMinuteOrTwo()
    lockPhone()
    waitForRingingScreen(ringsAt)
    waitUntil("the alarm sound plays") { alarmSoundIsPlaying() }
    waitUntil("the phone vibrates") { phoneIsVibrating() }

    checkNotNull(device.findObject(By.text("Dismiss"))) { "No Dismiss button" }.click()

    waitUntil("the alarm sound stops") { !alarmSoundIsPlaying() }
    // The app ends the vibration first, but Android can report it a moment later.
    waitUntil("the vibration stops") { !phoneIsVibrating() }
    // The pattern pauses for 800 ms, so silence must last longer than one pause.
    repeat(15) {
      assertFalse("The phone still vibrates", phoneIsVibrating())
      SystemClock.sleep(200)
    }
    assertFalse("The sound restarted", alarmSoundIsPlaying())
    assertTrue("The ringing screen must close", device.wait(Until.gone(By.text("Alarm ringing")), 5_000))
    assertTrue("Dismissing must not unlock the phone", keyguardManager.isDeviceLocked)

    unlockPhone()
    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("No alarms yet", substring = true).fetchSemanticsNodes().size == 1
    }
  }

  @Test
  fun theFirstSaveAsksToShowNotificationsAndDecliningKeepsTheAlarm() {
    assumeTrue(Build.VERSION.SDK_INT >= 33)
    val ringsAt = saveAlarmForTheNextMinuteOrTwo()

    declineNotifications()

    assertEquals(ringsAt.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
  }

  @Test
  fun withoutNotificationsTheOpenAppStillLetsThePersonDismissARingingAlarm() {
    assumeTrue(Build.VERSION.SDK_INT >= 33)
    val ringsAt = saveAlarmForTheNextMinuteOrTwo()
    declineNotifications()

    waitForRingingScreen(ringsAt)
    waitUntil("the alarm sound plays") { alarmSoundIsPlaying() }
    device.findObject(By.text("Dismiss")).click()

    waitUntil("the alarm sound stops") { !alarmSoundIsPlaying() }
  }

  @After
  fun unlockPhone() {
    if (!keyguardManager.isDeviceSecure) return
    // Enter the PIN before removing it. Removing it while locked can leave the lock screen stuck.
    device.wakeUp()
    shell("wm dismiss-keyguard")
    checkNotNull(
      device.wait(Until.findObject(By.res("com.android.systemui", "pinEntry")), 10_000)
    ) {
      "No PIN entry"
    }
    shell("input text $PIN")
    device.pressEnter()
    waitUntil("the phone unlocks") { !keyguardManager.isKeyguardLocked }
    shell("locksettings clear --old $PIN")
  }

  /**
   * The app's alarm list, which a test can only set by reflection. The app keeps it in a lazy
   * property that this process has already created before the test starts.
   */
  private val appsAlarms =
    AgentAlarmApplication::class.java.getDeclaredField("alarms\$delegate").apply {
      isAccessible = true
    }

  private fun useAsTheAppsAlarms(alarms: Alarms) {
    appsAlarms.set(context.applicationContext, lazyOf(alarms))
  }

  /** Saves through the app, leaving at least 30 seconds to lock the phone before it rings. */
  private fun saveAlarmForTheNextMinuteOrTwo(): Instant {
    allowExactAlarms()
    val local = LocalDateTime.now().plusSeconds(90).truncatedTo(ChronoUnit.MINUTES)
    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    chooseDate(local.toLocalDate())
    chooseTime(local.toLocalTime())
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()
    val ringsAt = local.atZone(ZoneId.systemDefault()).toInstant()
    assertEquals(ringsAt.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
    return ringsAt
  }

  private fun declineNotifications() {
    // The time was typed, so the keyboard was open. A tap on Android's request lands on the
    // keyboard instead if it is still closing.
    waitUntil("the keyboard closes") { !keyboardIsShown() }
    composeRule.onNodeWithText("Continue").performClick()
    val decline = By.res("com.android.permissioncontroller", "permission_deny_button")
    val button = checkNotNull(device.wait(Until.findObject(decline), 10_000)) { "No notification request" }
    device.waitForIdle()
    check(!keyboardIsShown()) { "The keyboard covers the notification request" }
    button.click()
    // On the hosted emulator Android's request sometimes drops a tap that arrives while its window
    // is still settling, with no keyboard in the way. Tap again while it stays open, at most twice.
    var taps = 1
    while (!device.wait(Until.gone(decline), 5_000)) {
      check(taps++ < 3) { "The notification request stayed open" }
      device.findObject(decline)?.click()
    }
    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("OK").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("OK").performClick()
  }

  private fun keyboardIsShown(): Boolean =
    InstrumentationRegistry.getInstrumentation().uiAutomation.windows.any {
      it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
    }

  private fun lockPhone() {
    shell("locksettings set-pin $PIN")
    device.sleep()
    waitUntil("the phone locks") { keyguardManager.isDeviceLocked && !device.isScreenOn }
  }

  private fun waitForRingingScreen(ringsAt: Instant) {
    val timeout = Duration.between(Instant.now(), ringsAt.plusSeconds(20)).toMillis()
    checkNotNull(device.wait(Until.findObject(By.text("Alarm ringing")), timeout)) {
      "No ringing screen"
    }
  }

  /** Whether Android reports a started alarm player that belongs to this app. */
  private fun alarmSoundIsPlaying(): Boolean =
    shell("dumpsys audio").lines().any {
      "u/pid:${context.applicationInfo.uid}/" in it &&
        "state:started" in it &&
        "usage=USAGE_ALARM" in it
    }

  private fun phoneIsVibrating(): Boolean =
    "currentState = VIBRATING" in shell("dumpsys vibrator_manager")

  private fun waitUntil(what: String, condition: () -> Boolean) {
    val deadline = SystemClock.elapsedRealtime() + 10_000
    while (!condition()) {
      check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting until $what" }
      SystemClock.sleep(200)
    }
  }

  private fun chooseDate(date: LocalDate) {
    composeRule.onNodeWithContentDescription("Choose date", substring = true).performClick()
    composeRule.onNodeWithContentDescription("Switch to text input mode").performClick()
    composeRule
      .onNode(hasSetTextAction() and hasText("Date", substring = true))
      .performTextReplacement(date.format(DateTimeFormatter.ofPattern("MMddyyyy")))
    composeRule.onNodeWithText("OK").performClick()
  }

  private fun chooseTime(time: LocalTime) {
    val hour = time.format(DateTimeFormatter.ofPattern("h"))
    composeRule
      .onNodeWithContentDescription("Switch to text input mode for the time input")
      .performClick()
    composeRule.onNodeWithContentDescription("for hour").performTextReplacement(hour)
    composeRule.onNodeWithContentDescription("for minutes").performTextReplacement("${time.minute}")
    composeRule.onNodeWithText(if (time.hour < 12) "AM" else "PM").performClick()
  }

  private fun allowNotifications() {
    if (Build.VERSION.SDK_INT >= 33) {
      shell("pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
    }
  }

  private fun allowExactAlarms() {
    if (Build.VERSION.SDK_INT >= 31) {
      shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    }
  }

  private fun shell(command: String): String =
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let {
      ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }

  private companion object {
    const val PIN = "1234"
  }
}
