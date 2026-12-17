package com.harshtandon.alarmmcp

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Rule
import org.junit.Test

class ConnectAssistantTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun connectAssistantOpensPairingAndReturnsToTheAlarmList() {
    // When all applicable permissions are already granted, pairing opens directly.
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device = UiDevice.getInstance(instrumentation)
    val app = instrumentation.targetContext.packageName
    if (Build.VERSION.SDK_INT >= 31) {
      device.executeShellCommand("appops set $app SCHEDULE_EXACT_ALARM allow")
    }
    if (Build.VERSION.SDK_INT >= 33) {
      device.executeShellCommand("pm grant $app android.permission.POST_NOTIFICATIONS")
    }
    if (Build.VERSION.SDK_INT >= 34) {
      device.executeShellCommand("appops set $app USE_FULL_SCREEN_INTENT allow")
    }

    composeRule.onNodeWithText("Connect assistant").performClick()
    composeRule.onNodeWithText("Connect Claude").assertIsDisplayed()

    composeRule.onNodeWithText("Back").performClick()
    composeRule.onNodeWithContentDescription("Add alarm").assertIsDisplayed()

    composeRule.onNodeWithText("Connect assistant").performClick()
    composeRule.onNodeWithText("Connect Claude").assertIsDisplayed()
    device.pressBack()
    composeRule.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
  }
}
