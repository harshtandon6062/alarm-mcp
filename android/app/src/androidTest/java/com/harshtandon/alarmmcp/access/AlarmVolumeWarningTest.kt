package com.harshtandon.alarmmcp.access

import android.media.AudioManager
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.TestPhone
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A muted alarm volume makes every alarm ring silently, so the app says so above the list, the
 * way Google Clock (AOSP DeskClock) does, and raises the volume only when the person taps Unmute
 * (#104). Android 9 and later keep the emulator's alarm volume at 1 or above, so most cases read
 * a stand-in alarm volume; the volume-change broadcast still comes from Android.
 */
@RunWith(AndroidJUnit4::class)
class AlarmVolumeWarningTest {
  @get:Rule val compose = createEmptyComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val app = context.applicationContext as AgentAlarmApplication
  private val phone = TestPhone(context)
  private val audio = context.getSystemService(AudioManager::class.java)
  private val realVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
  private val realStream = app.alarmVolume.stream
  private var screen: ActivityScenario<MainActivity>? = null

  /** Like the emulator's alarm volume: seven steps (Android reports "[1..7]"). */
  private class StandInStream(
    @Volatile override var volume: Int,
    @Volatile override var isMuted: Boolean = false,
  ) : AlarmStream {
    override val maxVolume = 7
    val changes = CopyOnWriteArrayList<Int>()

    override fun unmuteTo(index: Int) {
      changes += index
      volume = index
      isMuted = false
    }
  }

  @Before
  fun allowAlarms() {
    phone.allowAlarmsAndNotifications()
  }

  @After
  fun putThePhoneBack() {
    screen?.close()
    app.alarmVolume.stream = realStream
    audio.setStreamVolume(AudioManager.STREAM_ALARM, realVolume, 0)
    phone.shell("settings put system font_scale 1.0")
  }

  @Test
  fun aMutedAlarmVolumeIsShownOnceAnAlarmCouldRingAndOpeningTheAppLeavesItAlone() {
    val stream = StandInStream(volume = 0)
    app.alarmVolume.stream = stream
    open()
    assertShown(false, "with nothing to ring")

    haveAlarm()
    waitUntilShown(true)
    compose.onNodeWithText(MUTED).assertIsDisplayed()
    assertEquals("Opening the app changed the volume", emptyList<Int>(), stream.changes)
  }

  @Test
  fun unmuteRaisesTheVolumeOnlyWhenTappedAndTheBannerClears() {
    val stream = StandInStream(volume = 4, isMuted = true)
    app.alarmVolume.stream = stream
    haveAlarm()
    open()
    waitUntilShown(true)
    assertEquals(emptyList<Int>(), stream.changes)

    assertTakesATapOf48dp(unmuteButton()).performClick()

    // 11/16 of seven steps, rounded: the level Google Clock restores.
    assertEquals(listOf(5), stream.changes)
    waitUntilShown(false)
  }

  @Test
  fun theBannerFollowsVolumeChangesMadeWhileTheAppIsOpenAndWhenItReturns() {
    val stream = StandInStream(volume = 0)
    app.alarmVolume.stream = stream
    haveAlarm()
    open()
    waitUntilShown(true)

    // Raised in Android's volume panel: Android announces it, and the app reads the volume again.
    stream.volume = 3
    changeRealAlarmVolume()
    waitUntilShown(false)

    phone.device.pressHome()
    phone.waitUntil("the app leaves the screen") {
      !phone.device.hasObject(By.pkg(context.packageName))
    }
    stream.volume = 0
    screen?.close()
    open()
    waitUntilShown(true)
    assertEquals("Only the person may change the volume", emptyList<Int>(), stream.changes)
  }

  @Test
  fun atTheLargestTextTheWarningAndUnmuteStayReadable() {
    phone.shell("settings put system font_scale 2.0")
    phone.waitUntil("the text is largest") { context.resources.configuration.fontScale == 2f }
    app.alarmVolume.stream = StandInStream(volume = 0)
    haveAlarm()
    open()
    waitUntilShown(true)
    compose.onNodeWithText(MUTED).assertIsDisplayed()
    assertTakesATapOf48dp(unmuteButton().assertIsDisplayed())
  }

  /** Android's real alarm volume at its lowest step is quiet, not muted, and stays as it is. */
  @Test
  fun theLowestRealAlarmVolumeShowsNoWarningAndIsLeftAlone() {
    val lowest = audio.getStreamMinVolume(AudioManager.STREAM_ALARM)
    assertTrue("The emulator's lowest alarm volume is $lowest", lowest > 0)
    audio.setStreamVolume(AudioManager.STREAM_ALARM, lowest, 0)
    haveAlarm()
    open()
    compose.waitForIdle()
    assertShown(false, "at the lowest audible volume")
    assertEquals(lowest, audio.getStreamVolume(AudioManager.STREAM_ALARM))
  }

  private fun open() {
    screen = ActivityScenario.launch(MainActivity::class.java)
    compose.waitForIdle()
  }

  private fun haveAlarm() {
    val at = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES)
    val result = app.alarms.save(at, "Leave for the airport")
    check(result is SaveResult.Saved) { "Could not add an alarm: $result" }
  }

  /** Changes Android's real alarm volume by one step, which Android announces to open apps. */
  private fun changeRealAlarmVolume() {
    val now = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    val next = if (now < audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)) now + 1 else now - 1
    audio.setStreamVolume(AudioManager.STREAM_ALARM, next, 0)
  }

  /**
   * The button takes a tap across at least 48 by 48 dp, the size Android recommends, as #25 checks
   * it. Material buttons draw 40 dp tall and take taps across 48 dp.
   */
  private fun assertTakesATapOf48dp(node: SemanticsNodeInteraction): SemanticsNodeInteraction {
    val least = 48 * context.resources.displayMetrics.density - 1
    val touch = node.fetchSemanticsNode().touchBoundsInRoot
    assertTrue("Only $touch of Unmute takes a tap", touch.width >= least && touch.height >= least)
    return node
  }

  /** Its spoken label names what it unmutes. */
  private fun unmuteButton(): SemanticsNodeInteraction =
    compose.onNode(hasClickAction() and hasContentDescription("Unmute alarm volume"))

  private fun shown() =
    compose.onAllNodes(hasText(MUTED)).fetchSemanticsNodes().isNotEmpty()

  private fun assertShown(expected: Boolean, why: String) =
    assertEquals("Muted-volume banner $why", expected, shown())

  private fun waitUntilShown(expected: Boolean) {
    compose.waitUntil(10_000) { shown() == expected }
  }

  private companion object {
    const val MUTED = "Alarm volume muted"
  }
}
