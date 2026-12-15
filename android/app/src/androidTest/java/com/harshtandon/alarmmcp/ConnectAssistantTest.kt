package com.harshtandon.alarmmcp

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
    composeRule.onNodeWithText("Connect assistant").performClick()
    composeRule.onNodeWithText("Connect Claude").assertIsDisplayed()

    composeRule.onNodeWithText("Back").performClick()
    composeRule.onNodeWithContentDescription("Add alarm").assertIsDisplayed()

    composeRule.onNodeWithText("Connect assistant").performClick()
    composeRule.onNodeWithText("Connect Claude").assertIsDisplayed()
    UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
    composeRule.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
  }
}
