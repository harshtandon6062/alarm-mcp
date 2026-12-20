package com.harshtandon.alarmmcp.ui

import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.TestPhone
import com.harshtandon.alarmmcp.ringing.waitForText
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith

/**
 * Accessible device behaviour (#25): Android's own accessibility checks on every screen in light
 * and dark appearance, and the ringing and editing controls on a small screen at the largest text
 * and display size, upright and sideways, locked and unlocked. Changes the phone's display
 * settings and puts them back. Run only on a disposable emulator.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
  @get:Rule val compose = createAndroidComposeRule<MainActivity>()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarms = (context.applicationContext as AgentAlarmApplication).alarms
  private val phone = TestPhone(context)

  @get:Rule val test = TestName()

  @Before
  fun setUp() {
    if (test.methodName.startsWith("theFirstSave")) {
      phone.shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    } else {
      phone.allowAlarmsAndNotifications()
    }
  }

  @After
  fun restorePhone() {
    phone.unlock()
    phone.shell("cmd uimode night no")
  }

  @Test
  fun theAlarmListAndRecentPassAndroidsAccessibilityChecksInLightAndDark() {
    checkEveryScreen()
    haveAlarm(inHours(2), "Leave for the airport")
    val gym = haveAlarm(inHours(3), "Gym")
    alarms.setEnabled(gym.id, false)
    alarms.dismiss(setOf(haveAlarm(inHours(4), "Dentist").id))
    compose.onNodeWithText("Recent").performScrollTo().performClick()
    compose.onNodeWithText("Dentist").assertIsDisplayed()
    assertScreensPassChecks()

    compose.onNodeWithContentDescription("Settings").performClick()
    compose.onNodeWithText("Dark").performScrollTo().performClick()
    compose.onNodeWithText("Back").performScrollTo().performClick()
    compose.waitUntil(10_000) { isDark() }
    compose.onNodeWithText("Gym").assertIsDisplayed()
    assertScreensPassChecks()
  }

  /**
   * The runner withdraws notifications before a case whose name starts with "theFirstSave", so the
   * first save explains them. Withdrawing them here would stop the app, and this test with it.
   */
  @Test
  fun theFirstSaveItsEditorAndItsPermissionExplanationPassAndroidsAccessibilityChecks() {
    checkEveryScreen()
    compose.onNodeWithContentDescription("Add alarm").performClick()
    compose.onNodeWithText("New alarm").assertIsDisplayed()
    assertScreensPassChecks()

    compose
      .onNodeWithContentDescription("Switch to text input mode for the time input")
      .performScrollTo()
      .performClick()
    assertScreensPassChecks()

    compose.onNodeWithText("Save").performClick()
    compose.waitUntil(10_000) { has("Show alarm notifications?") }
    assertScreensPassChecks()
  }

  @Test
  fun settingsAndConnectedAssistantsPassAndroidsAccessibilityChecksInLightAndDark() {
    checkEveryScreen()
    compose.onNodeWithContentDescription("Settings").performClick()
    compose.onNodeWithText("Appearance").assertIsDisplayed()
    assertScreensPassChecks()
    compose.onNodeWithText("Dark").performScrollTo().performClick()
    compose.waitUntil(10_000) { isDark() }
    assertScreensPassChecks()

    compose.onNodeWithText("Connected assistants").performScrollTo().performClick()
    compose.waitUntil(10_000) { !has("Appearance") }
    assertScreensPassChecks()
  }

  @Test
  fun theRingingScreenPassesAndroidsAccessibilityChecks() {
    checkEveryScreen()
    ring("Leave for the airport", "Take passport")
    compose.waitForText(phone, "Dismiss all")
    assertScreensPassChecks()

    ringingButton("Dismiss all").performClick()
    phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
  }

  @Test
  fun theLockedRingingScreenKeepsItsControlsWholeOnASmallScreenAtTheLargestTextAndDisplaySize() {
    atTheLargestTextAndDisplaySizeOnASmallScreen(sideways = false) {
      phone.lock()
      ring(*LONG_LABELS)
      compose.waitForText(phone, "Dismiss all")
      assertWholeAndRoomyToTap(ringingButton("Snooze all"), "Snooze all")
      assertWholeAndRoomyToTap(ringingButton("Dismiss all"), "Dismiss all")

      ringingButton("Dismiss all").performClick()
      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      assertTrue("Dismissing must not unlock the phone", phone.isLocked)
    }
  }

  @Test
  fun theRingingScreenKeepsItsControlsWholeSidewaysOnASmallScreenAtTheLargestTextAndDisplaySize() {
    atTheLargestTextAndDisplaySizeOnASmallScreen(sideways = true) {
      ring(*LONG_LABELS)
      compose.waitForText(phone, "Dismiss all")
      assertWholeAndRoomyToTap(ringingButton("Snooze all"), "Snooze all")
      assertWholeAndRoomyToTap(ringingButton("Dismiss all"), "Dismiss all")

      val before = Instant.now()
      ringingButton("Snooze all").performClick()
      phone.waitUntil("the alarm sound stops") { phone.alarmSoundsPlaying() == 0 }
      val next = alarms.current.value.mapNotNull { it.nextRing }.min()
      assertFalse("Snoozed for under ten minutes", next.isBefore(before.plusSeconds(600)))
    }
  }

  @Test
  fun theEditorKeepsSaveWholeAndUsableOnASmallScreenAtTheLargestTextAndDisplaySize() {
    // The same checks at the phone's usual sizes, for comparison.
    compose.onNodeWithContentDescription("Add alarm").performClick()
    compose.onNodeWithText("New alarm").assertIsDisplayed()
    assertWholeAndRoomyToTap(button("Save"), "Save")
    button("Cancel").performClick()
    compose.waitUntil(10_000) { !has("New alarm") }

    atTheLargestTextAndDisplaySizeOnASmallScreen(sideways = false) { saveFromTheEditor() }
  }

  @Test
  fun theEditorKeepsSaveWholeAndUsableSidewaysOnASmallScreenAtTheLargestTextAndDisplaySize() {
    atTheLargestTextAndDisplaySizeOnASmallScreen(sideways = true) { saveFromTheEditor() }
  }

  /** Opens the editor, checks its buttons and the dial switch, and saves its suggested time. */
  private fun saveFromTheEditor() {
    compose.onNodeWithContentDescription("Add alarm").performClick()
    compose.onNodeWithText("New alarm").assertIsDisplayed()
    assertWholeAndRoomyToTap(button("Cancel"), "Cancel")
    assertWholeAndRoomyToTap(button("Save"), "Save")
    compose
      .onNodeWithContentDescription("Switch to text input mode for the time input")
      .performScrollTo()
      .assertIsDisplayed()
    assertWholeAndRoomyToTap(button("Save"), "Save")

    button("Save").performClick()
    compose.waitUntil(10_000) { alarms.current.value.size == 1 }
  }

  /**
   * Runs Android's accessibility checks, the ones Compose tests use, on every window the app shows
   * now. CI keeps no messages, so each kind of problem fails on its own line.
   */
  private fun assertScreensPassChecks() {
    if (Build.VERSION.SDK_INT < 34) return
    compose.waitForIdle()
    val validator = AccessibilityValidator().setRunChecksFromRootView(true)
    validator.setThrowExceptionForErrors(false)
    val errors =
      compose.runOnUiThread {
        val windows =
          WindowInspector.getGlobalWindowViews().filter {
            it.isAttachedToWindow && it.windowVisibility == View.VISIBLE
          }
        check(windows.isNotEmpty()) { "Nothing is shown" }
        windows
          .flatMap { validator.checkAndReturnResults(it) }
          .filter { it.type == AccessibilityCheckResultType.ERROR }
      }
    val problems = errors.map { it.sourceCheckClass.simpleName }.toSet()
    // What each control too small to tap says, to tell them apart by line.
    val small =
      errors
        .filter { it.sourceCheckClass.simpleName == "TouchTargetSizeCheck" }
        .map { (it.element?.text ?: it.element?.contentDescription)?.toString().orEmpty() }
    assertFalse("AM is too small to tap", small.any { it.contains("AM") })
    assertFalse("PM is too small to tap", small.any { it.contains("PM") })
    assertFalse("A clock number is too small to tap", small.any { it.matches(Regex("\\d{1,2}")) })
    errors
      .filter { it.sourceCheckClass.simpleName == "TouchTargetSizeCheck" }
      .filter { (it.element?.text ?: it.element?.contentDescription).isNullOrEmpty() }
      .forEach { unnamed ->
        // Temporary probe (#25): CI shows only line numbers, so the line says what the control is.
        val main = compose.activity.window.decorView
        val inEditor = if (unnamed.view?.rootView === main) 0 else 1
        val kind = unnamed.element?.className?.toString().orEmpty()
        val type =
          when {
            kind.endsWith("Button") -> 0
            kind.endsWith("ImageView") -> 1
            kind.endsWith("EditText") -> 2
            else -> 3
          }
        val bounds = unnamed.element?.boundsInScreen
        val density = context.resources.displayMetrics.density
        val low = if ((bounds?.height() ?: 0) < 40 * density) 1 else 0
        val narrow = if ((bounds?.width() ?: 0) < 40 * density) 1 else 0
        failAt(inEditor * 16 + type * 4 + low * 2 + narrow)
      }
    assertFalse("Too small to tap: $small", "TouchTargetSizeCheck" in problems)
    assertFalse("Text too faint: $problems", "TextContrastCheck" in problems)
    assertFalse("Picture too faint: $problems", "ImageContrastCheck" in problems)
    assertFalse("Nothing to say: $problems", "SpeakableTextPresentCheck" in problems)
    assertFalse("Said twice: $problems", "DuplicateSpeakableTextCheck" in problems)
    assertFalse("Overlapping taps: $problems", "DuplicateClickableBoundsCheck" in problems)
    assertFalse("Label not linked: $problems", "EditableContentDescCheck" in problems)
    assertFalse("Read out of order: $problems", "TraversalOrderCheck" in problems)
    assertFalse("Clipped text: $problems", "TextSizeCheck" in problems)
    assertFalse("Link without a name: $problems", "LinkPurposeUnclearCheck" in problems)
    assertFalse("Redundant description: $problems", "RedundantDescriptionCheck" in problems)
    assertFalse("Clickable span: $problems", "ClickableSpanCheck" in problems)
    assertTrue("Another problem: $problems", problems.isEmpty())
  }

  private fun failAt(code: Int) {
    when (code) {
      0 -> fail("main window, button, tall, wide")
      1 -> fail("main window, button, tall, narrow")
      2 -> fail("main window, button, low, wide")
      3 -> fail("main window, button, low, narrow")
      4 -> fail("main window, image, tall, wide")
      5 -> fail("main window, image, tall, narrow")
      6 -> fail("main window, image, low, wide")
      7 -> fail("main window, image, low, narrow")
      8 -> fail("main window, field, tall, wide")
      9 -> fail("main window, field, tall, narrow")
      10 -> fail("main window, field, low, wide")
      11 -> fail("main window, field, low, narrow")
      12 -> fail("main window, other, tall, wide")
      13 -> fail("main window, other, tall, narrow")
      14 -> fail("main window, other, low, wide")
      15 -> fail("main window, other, low, narrow")
      16 -> fail("editor, button, tall, wide")
      17 -> fail("editor, button, tall, narrow")
      18 -> fail("editor, button, low, wide")
      19 -> fail("editor, button, low, narrow")
      20 -> fail("editor, image, tall, wide")
      21 -> fail("editor, image, tall, narrow")
      22 -> fail("editor, image, low, wide")
      23 -> fail("editor, image, low, narrow")
      24 -> fail("editor, field, tall, wide")
      25 -> fail("editor, field, tall, narrow")
      26 -> fail("editor, field, low, wide")
      27 -> fail("editor, field, low, narrow")
      28 -> fail("editor, other, tall, wide")
      29 -> fail("editor, other, tall, narrow")
      30 -> fail("editor, other, low, wide")
      31 -> fail("editor, other, low, narrow")
    }
  }

  private fun checkEveryScreen() {
    assumeTrue("Android's checks need Android 14", Build.VERSION.SDK_INT >= 34)
  }

  /**
   * Runs [block] at the largest font size and display size on a small phone: 720 by 1280 pixels
   * at 360 dpi, the narrowest Android allows (320 dp), then puts the phone back as it was.
   */
  private fun atTheLargestTextAndDisplaySizeOnASmallScreen(sideways: Boolean, block: () -> Unit) {
    val autoRotate = phone.shell("settings get system accelerometer_rotation").trim()
    val rotation = phone.shell("settings get system user_rotation").trim()
    try {
      phone.shell("wm size 720x1280")
      phone.shell("wm density 360")
      phone.shell("settings put system font_scale 2.0")
      phone.shell("settings put system accelerometer_rotation 0")
      phone.shell("settings put system user_rotation ${if (sideways) 1 else 0}")
      val orientation =
        if (sideways) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
      compose.waitUntil(20_000) {
        val config = context.resources.configuration
        config.fontScale == 2f && config.densityDpi == 360 && config.orientation == orientation
      }
      compose.waitForIdle()
      block()
    } finally {
      phone.unlock()
      phone.shell("wm size reset")
      phone.shell("wm density reset")
      phone.shell("settings put system font_scale 1.0")
      phone.shell("settings put system user_rotation ${rotation.toIntOrNull() ?: 0}")
      phone.shell("settings put system accelerometer_rotation ${autoRotate.toIntOrNull() ?: 0}")
    }
  }

  /**
   * The button lies wholly on screen, its words are not cut off, and it takes a tap across at
   * least 48 by 48 dp, the size Android recommends.
   */
  private fun assertWholeAndRoomyToTap(node: SemanticsNodeInteraction, words: String) {
    compose.waitForIdle()
    val button = node.assertIsDisplayed().fetchSemanticsNode()
    val bounds = button.boundsInWindow
    val width = phone.device.displayWidth
    val height = phone.device.displayHeight
    assertTrue(
      "“$words” at $bounds is not wholly on the $width × $height screen",
      bounds.left >= 0f && bounds.top >= 0f && bounds.right <= width && bounds.bottom <= height,
    )
    val least = 48 * context.resources.displayMetrics.density - 1
    val touch = button.touchBoundsInRoot
    assertTrue("Only $touch of “$words” takes a tap", touch.width >= least && touch.height >= least)

    // The words are cut off only where something smaller holds them: button labels wrap and have no
    // height limit. Compose's own overflow flag is not used, because its semantics layout is laid
    // out again apart from the drawn one and flagged "Save" at the usual text size, though its box
    // was whole (Actions run 50589828902).
    val text = compose.onNode(hasText(words), useUnmergedTree = true).fetchSemanticsNode()
    val shown = text.boundsInRoot
    assertTrue(
      "“$words” is clipped by what holds it",
      shown.width >= text.size.width - 1 && shown.height >= text.size.height - 1,
    )
    val around = button.boundsInRoot
    assertTrue(
      "“$words” sticks out of its button",
      shown.left >= around.left - 1 && shown.top >= around.top - 1 &&
        shown.right <= around.right + 1 && shown.bottom <= around.bottom + 1,
    )
  }

  private fun button(words: String) = compose.onNode(hasText(words) and hasClickAction())

  /** A button on the ringing screen, which has its own window. The rule finds it there too. */
  private fun ringingButton(words: String) = button(words)

  private fun has(text: String) =
    compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

  /** Whether the app is drawn dark, read from the middle of the screen. */
  private fun isDark(): Boolean {
    val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    return Color.luminance(screen.getPixel(screen.width / 2, screen.height / 2)) < 0.2f
  }

  private fun inHours(hours: Long): Instant =
    Instant.now().plus(hours, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES)

  private fun haveAlarm(at: Instant, label: String): Alarm {
    val result = alarms.save(at, label)
    check(result is SaveResult.Saved) { "Could not add an alarm: $result" }
    compose.waitForIdle()
    return result.alarm
  }

  /** Requests alarms as an assistant, due together a few seconds from now. */
  private fun ring(vararg labels: String) {
    val at = Instant.now().plusSeconds(5)
    labels.forEach {
      val request =
        Alarm(
          id = UUID.randomUUID().toString(),
          scheduledAt = at,
          label = it,
          requestId = UUID.randomUUID().toString(),
          createdBy = "assistant",
        )
      checkNotNull(alarms.answer(request)) { "Could not request an alarm" }
    }
    phone.waitUntil("the alarm sound plays", 20_000) { phone.alarmSoundsPlaying() > 0 }
    assertEquals(1, phone.alarmSoundsPlaying())
  }

  private companion object {
    val LONG_LABELS =
      arrayOf(
        "Leave for the airport with both passports",
        "Charge the phone before the drive",
        "Take the boarding passes from the printer",
      )
  }
}
