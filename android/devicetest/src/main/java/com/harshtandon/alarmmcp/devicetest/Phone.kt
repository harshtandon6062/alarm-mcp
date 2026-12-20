package com.harshtandon.alarmmcp.devicetest

import android.app.AlarmManager
import android.app.KeyguardManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/** A person using Agent Alarm and Android settings on a phone. */
internal class Phone {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val alarmManager = instrumentation.context.getSystemService(AlarmManager::class.java)
  private val keyguard = instrumentation.context.getSystemService(KeyguardManager::class.java)
  val device: UiDevice = UiDevice.getInstance(instrumentation)

  /** Returns the app to a first launch with nothing optional granted. */
  fun startFresh() {
    denyExactAlarms()
    shell("pm clear $APP")
    allowFullScreen()
  }

  fun openApp() {
    shell("am start -W -n $APP/.MainActivity")
  }

  // Android settings change this for the whole UID. Withdrawing it that way kills the app.
  fun allowExactAlarms() = shell("appops set --uid $APP SCHEDULE_EXACT_ALARM allow")

  fun denyExactAlarms() {
    val running = process()
    val allowed = "allow" in shell("appops get --uid $APP SCHEDULE_EXACT_ALARM")
    shell("appops set --uid $APP SCHEDULE_EXACT_ALARM deny")
    // Android stops the app a moment later. Reopening it before then races that stop.
    if (allowed && running != null) waitUntil("Android stops the app") { process() != running }
  }

  /** The app's process id, or null while it is not running. */
  private fun process(): String? = shell("pidof $APP").trim().ifEmpty { null }

  fun allowNotifications() = shell("pm grant $APP android.permission.POST_NOTIFICATIONS")

  fun allowFullScreen() = shell("appops set $APP USE_FULL_SCREEN_INTENT allow")

  fun denyFullScreen() = shell("appops set $APP USE_FULL_SCREEN_INTENT deny")

  fun see(text: String) {
    checkNotNull(device.wait(Until.findObject(By.textContains(text)), TIMEOUT)) { "No “$text”" }
  }

  fun waitUntilGone(text: String) {
    check(device.wait(Until.gone(By.textContains(text)), TIMEOUT)) { "“$text” is still shown" }
  }

  fun shows(text: String): Boolean = device.hasObject(By.textContains(text))

  fun waitFor(text: String, withinMillis: Long): Boolean =
    device.wait(Until.hasObject(By.textContains(text)), withinMillis) ?: false

  /** Whether one of Agent Alarm's notifications has a button named [action], even if collapsed. */
  fun notificationOffers(action: String): Boolean =
    shell("dumpsys notification --noredact")
      .split("NotificationRecord(")
      .any { record -> "pkg=$APP" in record && "\"$action\"" in record }

  fun tap(label: String) {
    val target = By.text(label)
    checkNotNull(device.wait(Until.findObject(target), TIMEOUT)) { "No “$label”" }.click()
  }

  /** Opens the only alarm in the list, which shows its day below its time. */
  fun tapAlarm() {
    val day = By.text(Pattern.compile("(Today|Tomorrow) · .*"))
    checkNotNull(device.wait(Until.findObject(day), TIMEOUT)) { "No alarm is listed" }.click()
  }

  /** Taps the on or off switch of the only alarm in the list. */
  fun tapSwitch() = alarmSwitch().click()

  fun isSwitchOn(): Boolean = alarmSwitch().isChecked

  private fun alarmSwitch() =
    checkNotNull(device.wait(Until.findObject(By.pkg(APP).checkable(true)), TIMEOUT)) {
      "No alarm switch"
    }

  fun typeLabel(label: String) {
    val field = By.clazz("android.widget.EditText")
    checkNotNull(device.wait(Until.findObject(field), TIMEOUT)) { "No label field" }.text = label
  }

  fun tapIcon(description: String) {
    checkNotNull(device.wait(Until.findObject(By.desc(description)), TIMEOUT)) {
        "No “$description”"
      }
      .click()
  }

  fun allowInNotificationRequest() = answerNotificationRequest("permission_allow_button")

  fun declineInNotificationRequest() = answerNotificationRequest("permission_deny_button")

  private fun answerNotificationRequest(button: String) {
    val target = By.res("com.android.permissioncontroller", button)
    checkNotNull(device.wait(Until.findObject(target), TIMEOUT)) { "No notification request" }
      .click()
    // On the hosted emulator Android's request sometimes drops a tap that arrives while its window
    // is still settling. Tap again while it stays open, at most three taps in all.
    var taps = 1
    while (!device.wait(Until.gone(target), 5_000)) {
      check(taps++ < 3) { "The notification request stayed open" }
      device.findObject(target)?.click()
    }
  }

  /** Turns on the single switch of an Android special access page, then returns to the app. */
  fun allowInSettings() {
    checkNotNull(device.wait(Until.findObject(By.pkg(SETTINGS).checkable(true)), TIMEOUT)) {
        "Android settings did not open"
      }
      .click()
    checkNotNull(device.wait(Until.findObject(By.pkg(SETTINGS).checked(true)), TIMEOUT)) {
      "The switch did not turn on"
    }
    device.pressBack()
  }

  /** Moves the phone's clock for the duration of [block]. */
  fun atTime(epochMillis: Long, block: () -> Unit) {
    val shift = epochMillis - System.currentTimeMillis()
    shell("settings put global auto_time 0")
    try {
      shell("cmd alarm set-time $epochMillis")
      check(System.currentTimeMillis() >= epochMillis) { "The clock did not move" }
      block()
    } finally {
      shell("cmd alarm set-time ${System.currentTimeMillis() - shift}")
      shell("settings put global auto_time 1")
    }
  }

  /** Sets a PIN, turns the screen off and waits until the phone is locked. */
  fun lock() {
    shell("locksettings set-pin $PIN")
    device.sleep()
    waitUntil("the phone locks") { keyguard.isDeviceLocked && !device.isScreenOn }
  }

  val isLocked: Boolean
    get() = keyguard.isDeviceLocked

  /** Enters the PIN and removes it. Does nothing on a phone without one. */
  fun unlock() {
    if (!keyguard.isDeviceSecure) return
    // Enter the PIN before removing it. Removing it while locked can leave the lock screen stuck.
    device.wakeUp()
    val shown =
      (1..4).any {
        shell("wm dismiss-keyguard")
        device.wait(Until.hasObject(PIN_ENTRY), 3_000)
      }
    check(shown) { "No PIN entry" }
    shell("input text $PIN")
    device.pressEnter()
    waitUntil("the phone unlocks") { !keyguard.isKeyguardLocked }
    shell("locksettings clear --old $PIN")
  }

  /** Whether the lock screen is asking for the PIN. */
  fun asksForPin(): Boolean = device.hasObject(PIN_ENTRY)

  /** Started alarm sounds that belong to Agent Alarm, as Android reports them. */
  fun alarmSoundsPlaying(): Int {
    val packages = shell("cmd package list packages -U $APP")
    // The filter also lists this test app, whose name starts the same way.
    val line = Regex("""^package:${Regex.escape(APP)} uid:(\d+)""", RegexOption.MULTILINE)
    val uid = checkNotNull(line.find(packages)) { "Agent Alarm is not installed" }
      .groupValues[1]
    return shell("dumpsys audio").lines().count {
      "u/pid:$uid/" in it && "state:started" in it && "usage=USAGE_ALARM" in it
    }
  }

  /**
   * Leaves the phone screen off, on battery and in Doze's deep idle for the duration of [block], as
   * a phone left still on a table. Android holds ordinary alarms until Doze ends.
   */
  fun asleepInDoze(block: () -> Unit) {
    shell("input keyevent KEYCODE_SLEEP")
    shell("dumpsys battery unplug")
    try {
      shell("dumpsys deviceidle enable deep")
      val forced = shell("dumpsys deviceidle force-idle deep")
      check("deep idle" in forced) { "Doze did not start: $forced" }
      block()
    } finally {
      shell("dumpsys deviceidle unforce")
      shell("dumpsys battery reset")
      shell("input keyevent KEYCODE_WAKEUP")
      shell("wm dismiss-keyguard")
    }
  }

  /** Whether Agent Alarm has posted a notification whose text includes [text], read from Android. */
  fun hasNotification(text: String): Boolean =
    shell("dumpsys notification --noredact")
      .split("NotificationRecord(")
      .any { record -> "pkg=$APP" in record && text in record }

  fun rings(withinMillis: Long): Boolean =
    device.wait(Until.hasObject(By.text("Alarm ringing")), withinMillis) ?: false

  /** The time Android shows for the next alarm clock, in epoch milliseconds. */
  fun nextAlarm(): Long? = alarmManager.nextAlarmClock?.triggerTime

  /** How many rings Android holds for Agent Alarm. */
  fun scheduledRings(): Int = receiverAlarms("RTC_WAKEUP")

  /** Agent Alarm's alarms of one type, such as RTC_WAKEUP or RTC, that go to its alarm receiver. */
  fun receiverAlarms(type: String): Int = appAlarms(type).count { "AlarmReceiver" in it }

  /** What Android's alarm list names each of Agent Alarm's alarms, for failure messages. */
  fun alarmTags(): List<String> = appAlarms("RTC_WAKEUP") + appAlarms("RTC")

  private fun appAlarms(type: String): List<String> {
    val header = Regex("""^\s*$type #\d+: Alarm\{.* $APP\}""")
    val lines = shell("dumpsys alarm").lines()
    return lines.indices
      .filter { header.containsMatchIn(lines[it]) }
      .map { index ->
        val tag = lines.drop(index + 1).take(3).firstOrNull { "tag=" in it }.orEmpty()
        "$type " + tag.substringAfter("tag=").trim().replace(Regex("[^\\w.*:/$]"), "?")
      }
  }

  fun shell(command: String): String =
    instrumentation.uiAutomation.executeShellCommand(command).let {
      ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { out -> out.readText() }
    }

  companion object {
    const val APP = "com.harshtandon.alarmmcp"
    private const val SETTINGS = "com.android.settings"
    private const val TIMEOUT = 10_000L
    private const val PIN = "1234"
    private val PIN_ENTRY = By.res("com.android.systemui", "pinEntry")
  }
}

internal fun waitUntil(what: String, timeoutMillis: Long = 10_000, condition: () -> Boolean) {
  val deadline = SystemClock.elapsedRealtime() + timeoutMillis
  while (!condition()) {
    check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting until $what" }
    SystemClock.sleep(200)
  }
}
