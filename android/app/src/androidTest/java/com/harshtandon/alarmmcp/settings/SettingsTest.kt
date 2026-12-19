package com.harshtandon.alarmmcp.settings

import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.harshtandon.alarmmcp.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Settings reached from the alarm list, as a person uses it (#23). */
class SettingsTest {
  @get:Rule val compose = createAndroidComposeRule<MainActivity>()

  private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

  private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

  private fun openSettings() {
    compose.onNodeWithContentDescription("Settings").performClick()
    compose.onNodeWithText("Appearance").assertIsDisplayed()
  }

  private fun backToTheList() {
    tap("Back")
    compose.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
  }

  /** Whether the empty alarm list is drawn dark, read from its pixels. */
  private fun listIsDark(): Boolean {
    compose.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
    val image = compose.onRoot().captureToImage().asAndroidBitmap()
    val pixel = image.getPixel(image.width / 4, image.height * 3 / 5)
    return Color.luminance(pixel) < 0.5f
  }

  private fun waitForTheList(dark: Boolean) =
    compose.waitUntil(10_000) { runCatching { listIsDark() == dark }.getOrDefault(false) }

  @Test fun settingsOpensFromTheAlarmListAndBackReturnsToIt() {
    openSettings()
    backToTheList()
    openSettings()
    device.pressBack()
    compose.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
  }

  @Test fun aChosenAppearanceAppliesToTheWholeAppAndIsKept() {
    assertFalse(listIsDark())
    openSettings()
    tap("Dark")
    compose.onNodeWithText("Dark").assertIsSelected()
    backToTheList()
    assertTrue(listIsDark())
    compose.activityRule.scenario.recreate()
    waitForTheList(dark = true)
    openSettings()
    compose.onNodeWithText("Dark").assertIsSelected()
    tap("System default")
    backToTheList()
    assertFalse(listIsDark())
  }

  @Test fun systemDefaultFollowsThePhoneAndLightOverridesIt() {
    val before = device.executeShellCommand("cmd uimode night").trim()
    try {
      device.executeShellCommand("cmd uimode night yes")
      waitForTheList(dark = true)
      openSettings()
      compose.onNodeWithText("System default").assertIsSelected()
      tap("Light")
      backToTheList()
      assertFalse(listIsDark())
    } finally {
      device.executeShellCommand(if (before.endsWith("yes")) "cmd uimode night yes" else "cmd uimode night no")
    }
  }

  @Test fun permissionsOpenAndroidsSettingsForTheApp() {
    openSettings()
    tap("Permissions")
    assertTrue(device.wait(Until.hasObject(By.pkg("com.android.settings").depth(0)), 10_000))
    device.pressBack()
    compose.onNodeWithText("Appearance").assertIsDisplayed()
  }

  @Test fun connectedAssistantsOpensTheirListAndBackReturnsToSettings() {
    openSettings()
    tap("Connected assistants")
    compose.onNodeWithText("No assistants are connected.").assertIsDisplayed()
    tap("Back")
    compose.onNodeWithText("Appearance").assertIsDisplayed()
  }
}
