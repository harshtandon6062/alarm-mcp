package com.harshtandon.alarmmcp.pairing

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AssistantsTest {
  @get:Rule val compose = createComposeRule()

  private val connectedAt = Instant.parse("2026-12-14T06:00:00Z")
  private val first = Assistant("00000000-0000-0000-0000-000000000001", "Claude", connectedAt, false)
  private val second =
    Assistant("00000000-0000-0000-0000-000000000002", "Claude", connectedAt.plusSeconds(86_400), false)
  private val disconnected = mutableListOf<Assistant>()
  private var connecting = 0

  private fun show(vararg assistants: Assistant) =
    compose.setContent {
      AssistantsList(
        assistants = assistants.toList(),
        busy = false,
        onDisconnect = { disconnected.add(it) },
        onConnect = { connecting++ },
        onBack = {},
      )
    }

  private fun date(instant: Instant) =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
      .format(instant)

  @Test fun showsEachAssistantWithItsConnectionDateAndADisconnectAction() {
    show(first, second)
    compose.onNodeWithText("Connected ${date(first.connectedAt)}").assertIsDisplayed()
    compose.onNodeWithText("Connected ${date(second.connectedAt)}").assertIsDisplayed()
    compose.onAllNodesWithText("Claude").assertCountEquals(2)
    compose.onAllNodesWithText("Disconnect").assertCountEquals(2)
    compose.onNodeWithText("Connect another assistant").performClick()
    compose.runOnIdle { assertEquals(1, connecting) }
  }

  @Test fun confirmsAndExplainsWhatSurvivesBeforeDisconnecting() {
    show(first, second)
    compose.onAllNodesWithText("Disconnect")[1].performClick()
    compose.onNodeWithText("Disconnect Claude?").assertIsDisplayed()
    compose.onNodeWithText("no longer view or change", substring = true).assertIsDisplayed()
    compose.onNodeWithText("haven’t reached this phone are discarded", substring = true)
      .assertIsDisplayed()
    compose.onNodeWithText("Alarms already on this phone stay", substring = true)
      .assertIsDisplayed()
    compose.onNodeWithText("Other assistants stay connected", substring = true).assertIsDisplayed()
    compose.onNodeWithText("may already have taken effect", substring = true).assertIsDisplayed()
    compose.onNodeWithText("new code", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Cancel").performClick()
    compose.onNodeWithText("Disconnect Claude?").assertDoesNotExist()
    compose.runOnIdle { assertEquals(emptyList<Assistant>(), disconnected) }
    compose.onAllNodesWithText("Disconnect")[1].performClick()
    compose.onNode(hasText("Disconnect") and hasAnyAncestor(isDialog())).performClick()
    compose.runOnIdle { assertEquals(listOf(second), disconnected) }
  }

  @Test fun aPendingDisconnectionWarnsThatTheServerMayStillAllowAccess() {
    show(first.copy(disconnectPending = true), second)
    compose.onNodeWithText("Disconnect pending").assertIsDisplayed()
    compose.onNodeWithText("server may still allow access", substring = true).assertIsDisplayed()
    // Only the connected assistant can be disconnected.
    compose.onAllNodesWithText("Disconnect").assertCountEquals(1)
  }

  @Test fun withNoAssistantsOffersToConnectOne() {
    show()
    compose.onNodeWithText("No assistants are connected.").assertIsDisplayed()
    compose.onNodeWithText("Connect assistant").performClick()
    compose.runOnIdle { assertEquals(1, connecting) }
  }

  @Test fun showsWhenEachAssistantLastSentARequest() {
    val at = Instant.parse("2026-12-18T09:30:00Z")
    show(first.copy(lastActivity = at), second)
    val time =
      DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault()).format(at)
    compose.onNodeWithText("Last request $time").assertIsDisplayed()
    compose.onNodeWithText("No requests yet").assertIsDisplayed()
  }

  @Test fun anAssistantNotYetFinishedInTheBrowserIsNotShownAsConnected() {
    show(first.copy(finishing = true), second)
    compose.onNodeWithText("Finish connecting in Claude").assertIsDisplayed()
    compose.onNodeWithText("Return to Claude and select Continue", substring = true)
      .assertIsDisplayed()
    compose.onNodeWithText("Connected ${date(first.connectedAt)}").assertDoesNotExist()
    compose.onNodeWithText("Connected ${date(second.connectedAt)}").assertIsDisplayed()
    // A half-finished connection can still be cancelled from here.
    compose.onAllNodesWithText("Disconnect").assertCountEquals(2)
  }
}
