package com.harshtandon.alarmmcp.pairing

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ApprovalTest {
  @get:Rule val compose = createComposeRule()

  @Test fun offersConnectorBeforeGeneratingCode() {
    compose.setContent {
      PairingScreen("https://alarm.example", java.io.File("."), onApproved = {}, onDone = {})
    }
    compose.onNodeWithText("https://alarm.example/mcp").assertIsDisplayed()
    compose.onNodeWithText("Generate code").assertIsDisplayed()
    compose.onNodeWithText("Allow").assertDoesNotExist()
  }

  @Test fun showsClaudeAndFullScopeBeforeAChoice() {
    val decisions = mutableListOf<Boolean>()
    compose.setContent {
      ApprovalPrompt("Claude", busy = false) { decisions.add(it) }
    }
    compose.onNodeWithText("Allow Claude to manage alarms?").assertIsDisplayed()
    compose.onNodeWithText("all current alarms", substring = true).assertIsDisplayed()
    compose.onNodeWithText("manually", substring = true).assertIsDisplayed()
    compose.onNodeWithText("metadata from other assistants", substring = true).assertIsDisplayed()
    compose.runOnIdle { assertEquals(emptyList<Boolean>(), decisions) }
    compose.onNodeWithText("Cancel").performClick()
    compose.onNodeWithText("Allow").performClick()
    compose.runOnIdle { assertEquals(listOf(false, true), decisions) }
  }
}
