package com.harshtandon.alarmmcp

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.ringing.TestPhone
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TEMPORARY probe for #71 and #80, removed before hand-off. The CI log keeps only line numbers, so
 * each outcome fails on its own line. Hypothesis: a tap on Save while the keyboard is still opening
 * or closing is lost, because the editor's bottom bar moves with the keyboard.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardSaveProbeTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val phone = TestPhone(InstrumentationRegistry.getInstrumentation().targetContext)

  @Before
  fun allow() {
    phone.allowAlarmsAndNotifications()
  }

  /** As in #80: switching to typing focuses the hour field, then Save at once. */
  @Test
  fun saveAtOnceAfterTypingModeOpensTheKeyboard() {
    var lost = 0
    var moved = 0
    repeat(30) {
      composeRule.onNodeWithContentDescription("Add alarm").performClick()
      composeRule
        .onNodeWithContentDescription("Switch to text input mode for the time input")
        .performClick()
      if (pressSaveAndCheckLost()) lost++
      if (lastMoved) moved++
      closeEditorAndGuides()
    }
    assertTrue(lost == 0 || moved == 0) // line 52: lost clicks while Save was moving
    assertTrue(lost == 0) // line 53: lost clicks without measured movement
    assertTrue(moved == 0) // line 54: Save moved but no click was lost
  }

  /** As in #71: typed time and label, the screen recreated, then Save at once. */
  @Test
  fun saveAtOnceAfterTheScreenIsRecreatedWithTheKeyboardOpen() {
    var lost = 0
    var moved = 0
    repeat(15) {
      composeRule.onNodeWithContentDescription("Add alarm").performClick()
      composeRule
        .onNodeWithContentDescription("Switch to text input mode for the time input")
        .performClick()
      composeRule.onNodeWithContentDescription("for hour").performTextReplacement("7")
      composeRule.onNodeWithContentDescription("for minutes").performTextReplacement("25")
      composeRule.onNodeWithText("PM").performClick()
      composeRule
        .onNode(hasSetTextAction() and hasText("Label (optional)"))
        .performScrollTo()
        .performTextReplacement("Leave for the airport")
      composeRule.activityRule.scenario.recreate()
      if (pressSaveAndCheckLost()) lost++
      if (lastMoved) moved++
      closeEditorAndGuides()
    }
    assertTrue(lost == 0 || moved == 0) // line 79: lost clicks while Save was moving
    assertTrue(lost == 0) // line 80: lost clicks without measured movement
    assertTrue(moved == 0) // line 81: Save moved but no click was lost
  }

  /** Measures, without saving, whether Save is still going to move when the test would tap it. */
  @Test
  fun isSaveStillMovingWhenTheTestWouldTapIt() {
    var moving = 0
    val tries = 15
    repeat(tries) { attempt ->
      composeRule.onNodeWithContentDescription("Add alarm").performClick()
      composeRule
        .onNodeWithContentDescription("Switch to text input mode for the time input")
        .performClick()
      if (attempt % 2 == 1) {
        composeRule.onNodeWithContentDescription("for hour").performTextReplacement("7")
        composeRule
          .onNode(hasSetTextAction() and hasText("Label (optional)"))
          .performScrollTo()
          .performTextReplacement("Leave for the airport")
        composeRule.activityRule.scenario.recreate()
      }
      val atTap = savePosition()
      SystemClock.sleep(1_500)
      composeRule.waitForIdle()
      if (savePosition() != atTap) moving++
      closeEditorAndGuides()
    }
    assertTrue(moving == 0 || moving == tries) // line 108: Save moving on some taps only
    assertTrue(moving != tries) // line 109: Save moving on every tap
    assertTrue(moving != 0) // line 110: Save never moving at the tap
  }

  private var lastMoved = false

  private fun savePosition(): Offset =
    composeRule.onNodeWithText("Save").fetchSemanticsNode().positionOnScreen

  private fun pressSaveAndCheckLost(): Boolean {
    val before = savePosition()
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()
    val lost = composeRule.onAllNodesWithTextCount("New alarm") > 0
    if (lost) {
      SystemClock.sleep(1_500)
      composeRule.waitForIdle()
      lastMoved = savePosition() != before
    } else {
      lastMoved = false
    }
    return lost
  }

  private fun waitUntilSaveIsStill() {
    var last = savePosition()
    var stillSince = SystemClock.uptimeMillis()
    val deadline = stillSince + 10_000
    while (SystemClock.uptimeMillis() < deadline) {
      SystemClock.sleep(50)
      composeRule.waitForIdle()
      val now = savePosition()
      if (now != last) {
        last = now
        stillSince = SystemClock.uptimeMillis()
      } else if (SystemClock.uptimeMillis() - stillSince >= 1_000) {
        return
      }
    }
  }

  private fun closeEditorAndGuides() {
    repeat(20) {
      composeRule.waitForIdle()
      SystemClock.sleep(300)
      when {
        composeRule.onAllNodesWithTextCount("Not now") > 0 ->
          composeRule.onNodeWithText("Not now").performClick()
        composeRule.onAllNodesWithTextCount("OK") > 0 ->
          composeRule.onNodeWithText("OK").performClick()
        composeRule.onAllNodesWithTextCount("New alarm") > 0 -> {
          waitUntilSaveIsStill()
          composeRule.onNodeWithText("Cancel").performClick()
        }
        else -> return
      }
    }
  }

  private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onAllNodesWithTextCount(
    text: String
  ): Int = onAllNodes(hasText(text)).fetchSemanticsNodes().size
}
