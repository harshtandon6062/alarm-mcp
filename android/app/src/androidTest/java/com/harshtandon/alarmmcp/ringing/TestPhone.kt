package com.harshtandon.alarmmcp.ringing

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.time.Instant

/** What a person can do to the phone, and hear or feel from it, around a ringing alarm. */
class TestPhone(private val context: Context) {
  val device: UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
  private val keyguardManager = context.getSystemService(KeyguardManager::class.java)

  private val startedAt = Instant.now()
  private val startedElapsed = SystemClock.elapsedRealtime()

  val isLocked: Boolean
    get() = keyguardManager.isDeviceLocked

  /** Started alarm players that belong to this app, as Android reports them. */
  fun alarmSoundsPlaying(): Int =
    shell("dumpsys audio").lines().count {
      "u/pid:${context.applicationInfo.uid}/" in it &&
        "state:started" in it &&
        "usage=USAGE_ALARM" in it
    }

  fun isVibrating(): Boolean = "currentState = VIBRATING" in shell("dumpsys vibrator_manager")

  fun allowAlarmsAndNotifications() {
    if (Build.VERSION.SDK_INT >= 31) {
      shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    }
    if (Build.VERSION.SDK_INT >= 33) {
      shell("pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
    }
  }

  fun lock() {
    shell("locksettings set-pin $PIN")
    device.sleep()
    waitUntil("the phone locks") { isLocked && !device.isScreenOn }
  }

  fun unlock() {
    if (!keyguardManager.isDeviceSecure) return
    // Enter the PIN before removing it. Removing it while locked can leave the lock screen stuck.
    device.wakeUp()
    // Android drops the request while a closing alarm screen is still uncovering the lock screen.
    val pinEntry = By.res("com.android.systemui", "pinEntry")
    val shown =
      (1..4).any {
        shell("wm dismiss-keyguard")
        device.wait(Until.hasObject(pinEntry), 3_000)
      }
    check(shown) { "No PIN entry" }
    shell("input text $PIN")
    device.pressEnter()
    waitUntil("the phone unlocks") { !keyguardManager.isKeyguardLocked }
    shell("locksettings clear --old $PIN")
  }

  /**
   * Runs [block] on a phone with no default alarm, ringtone or notification sound, as on a new
   * phone before it has scanned its own sounds (#66), then puts back the defaults it had.
   */
  fun withoutDefaultSounds(block: () -> Unit) {
    val saved = DEFAULT_SOUNDS.associateWith { shell("settings get system $it").trim() }
    try {
      DEFAULT_SOUNDS.forEach { shell("settings delete system $it") }
      block()
    } finally {
      // A sound the phone chose while the block ran stays: the phone chooses each one only once.
      saved
        .filterValues { it != "null" && it.isNotEmpty() }
        .forEach { (name, value) -> shell("settings put system $name $value") }
    }
  }

  /** Moves the phone's clock so a later alarm comes due without waiting for it. */
  fun moveClockTo(time: Instant) {
    shell("settings put global auto_time 0")
    shell("cmd alarm set-time ${time.toEpochMilli()}")
  }

  fun restoreClock() {
    val sinceStart = SystemClock.elapsedRealtime() - startedElapsed
    moveClockTo(startedAt.plusMillis(sinceStart))
    shell("settings put global auto_time 1")
  }

  /** Reaches Android's limit on registered alarms for the duration of [block]. */
  fun whileAndroidRefusesNewAlarms(block: () -> Unit) {
    val alarmManager = context.getSystemService(AlarmManager::class.java)
    val at = System.currentTimeMillis() + 7 * 24 * 60 * 60 * 1_000L
    val added = mutableListOf<PendingIntent>()
    try {
      val refused =
        runCatching {
            repeat(1_000) {
              val intent =
                Intent("com.harshtandon.alarmmcp.test.FILLER").setPackage(context.packageName)
              val filler =
                PendingIntent.getBroadcast(context, it, intent, PendingIntent.FLAG_IMMUTABLE)
              alarmManager.set(AlarmManager.RTC, at, filler)
              added += filler
            }
          }
          .exceptionOrNull() is IllegalStateException
      check(refused) { "Android accepted ${added.size} alarms" }
      block()
    } finally {
      added.forEach(alarmManager::cancel)
    }
  }

  fun waitForText(text: String, timeoutMillis: Long = 15_000) =
    checkNotNull(device.wait(Until.findObject(By.text(text)), timeoutMillis)) { "\"$text\" is not shown" }

  fun waitForTextContaining(text: String) =
    checkNotNull(device.wait(Until.findObject(By.textContains(text)), 15_000)) {
      "\"$text\" is not shown"
    }

  fun waitUntil(what: String, timeoutMillis: Long = 10_000, condition: () -> Boolean) {
    val deadline = SystemClock.elapsedRealtime() + timeoutMillis
    while (!condition()) {
      check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting until $what" }
      SystemClock.sleep(200)
    }
  }

  fun shell(command: String): String =
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let {
      ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }

  private companion object {
    const val PIN = "1234"
    val DEFAULT_SOUNDS = listOf("alarm_alert", "ringtone", "notification_sound")
  }
}
