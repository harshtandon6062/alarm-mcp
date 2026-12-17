package com.harshtandon.alarmmcp.pairing

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The connection screen against a stand-in for the Worker's phone endpoints. */
class PairingScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val worker = StubWorker()
  @Volatile private var elapsedMillis = 1_000_000L

  @After fun stopWorker() = worker.close()

  @Test
  fun theConnectorUrlAndCodeCanBeCopied() {
    open()
    compose.onNodeWithText("Copy URL").performScrollTo().performClick()
    assertEquals("http://127.0.0.1:8787/mcp", clipboard())

    generateCode()
    compose.onNodeWithText(worker.codes.last()).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Copy code").performScrollTo().performClick()
    assertEquals(worker.codes.last(), clipboard())
  }

  @Test
  fun theCodeCountsDownAndDisappearsWhenItExpires() {
    open()
    generateCode()
    compose.onNodeWithText("Expires in 5:00").assertExists()

    elapsedMillis += 61_000
    waitFor("Expires in 3:59")

    elapsedMillis += 239_000
    waitFor("This code has expired. Generate a new one.")
    compose.onNodeWithText(worker.codes.last()).assertDoesNotExist()
    compose.onNodeWithText("Generate code").assertIsEnabled()
  }

  @Test
  fun aNewCodeReplacesTheOldOneAndRestartsTheCountdown() {
    open()
    generateCode()
    elapsedMillis += 120_000
    waitFor("Expires in 3:00")

    compose.onNodeWithText("Generate new code").performScrollTo().performClick()
    waitFor("Expires in 5:00")

    assertEquals(2, worker.codes.size)
    compose.onNodeWithText(worker.codes.first()).assertDoesNotExist()
    compose.onNodeWithText(worker.codes.last()).assertExists()
  }

  @Test
  fun theCodeSurvivesLeavingForClaude() {
    val restoration = StateRestorationTester(compose)
    restoration.setContent { Screen() }
    generateCode()
    elapsedMillis += 60_000

    restoration.emulateSavedInstanceStateRestore()

    waitFor("Expires in 4:00")
    compose.onNodeWithText(worker.codes.last()).assertExists()
  }

  @Test
  fun allowingClaudeConfirmsTheConnectionWithAnExample() {
    openApprovalPrompt()
    assertEquals(emptyList<String>(), worker.decisions)

    compose.onNodeWithText("Allow").performClick()

    waitFor("Claude is approved")
    compose.onNodeWithText("“Set an alarm for 7 AM tomorrow.”", substring = true).assertExists()
    compose.onNodeWithText("another phone", substring = true).assertExists()
    compose.onNodeWithText("Done").assertExists()
    assertEquals(listOf("approved"), worker.decisions)
  }

  @Test
  fun anUnconfirmedAllowCanStillBeCancelled() {
    openApprovalPrompt()
    worker.dropAllow = true
    compose.onNodeWithText("Allow").performClick()

    waitFor("Claude may already have access")
    compose.onNodeWithText("Allow").assertIsEnabled()
    compose.onNodeWithText("Cancel").assertIsEnabled().performClick()

    waitFor("Connection cancelled.")
    assertEquals(listOf("cancelled"), worker.decisions)
  }

  @Test
  fun aLostAllowReplyCanBeRetriedAfterRestoringTheScreen() {
    val restoration = StateRestorationTester(compose)
    restoration.setContent { Screen() }
    enterCode()
    worker.loseAllowReply = true
    compose.onNodeWithText("Allow").performClick()
    waitFor("Claude may already have access")

    restoration.emulateSavedInstanceStateRestore()

    waitFor("Claude may already have access")
    worker.loseAllowReply = false
    compose.onNodeWithText("Allow").performClick()
    waitFor("Claude is approved")
    assertEquals(1, worker.codes.size)
    assertEquals(listOf("approved", "approved"), worker.decisions)
  }

  @Test
  fun cancellingLeavesClaudeUnconnected() {
    openApprovalPrompt()

    compose.onNodeWithText("Cancel").performClick()

    waitFor("Connection cancelled.")
    compose.onNodeWithText("Generate code").assertExists()
    assertEquals(listOf("cancelled"), worker.decisions)
  }

  private fun open() = compose.setContent { Screen() }

  private fun openApprovalPrompt() {
    open()
    enterCode()
  }

  private fun enterCode() {
    generateCode()
    worker.codeEntered = true
    compose.onNodeWithText("Check for request").performScrollTo().performClick()
    waitFor("Allow Claude to manage alarms?")
  }

  @Composable
  private fun Screen() {
    PairingScreen(
      origin = "http://127.0.0.1:8787",
      noBackupFilesDir = compose.activity.noBackupFilesDir,
      onDone = {},
      elapsedMillis = { elapsedMillis },
    )
  }

  private fun generateCode() {
    compose.onNodeWithText("Generate code").performScrollTo().performClick()
    waitFor("Copy code")
  }

  private fun waitFor(text: String) =
    compose.waitUntil(10_000) {
      compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

  private fun clipboard(): String? =
    compose.runOnIdle {
      compose.activity
        .getSystemService(ClipboardManager::class.java)
        .primaryClip
        ?.getItemAt(0)
        ?.text
        ?.toString()
    }
}
