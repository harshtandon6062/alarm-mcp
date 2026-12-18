package com.harshtandon.alarmmcp.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The Settings screen on its own, with links this build may not have (#23). */
class SettingsScreenTest {
  @get:Rule val compose = createComposeRule()

  private val links =
    AboutLinks(
      privacy = "https://alarm.example/privacy",
      terms = "https://alarm.example/terms",
      help = "https://alarm.example/help",
      report = "https://alarm.example/report",
    )
  private val chosen = mutableListOf<Appearance>()
  private val opened = mutableListOf<String>()
  private var permissions = 0
  private var assistants = 0
  private var instructions = 0
  private var back = 0

  private fun show(
    appearance: Appearance = Appearance.System,
    links: AboutLinks = this.links,
    canConnect: Boolean = true,
  ) =
    compose.setContent {
      SettingsList(
        appearance = appearance,
        onAppearance = { chosen.add(it) },
        version = "1.2.3",
        links = links,
        onOpenLink = { opened.add(it) },
        onPermissions = { permissions++ },
        onAssistants = { assistants++; Unit }.takeIf { canConnect },
        onConnectionInstructions = { instructions++; Unit }.takeIf { canConnect },
        onBack = { back++ },
      )
    }

  private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

  @Test fun theCurrentAppearanceIsSelectedAndChoosingAnotherReportsIt() {
    show(appearance = Appearance.Dark)
    compose.onNodeWithText("Dark").assertIsSelected()
    compose.onNodeWithText("Light").assertIsNotSelected()
    compose.onNodeWithText("System default").assertIsNotSelected()
    tap("Light")
    tap("System default")
    compose.runOnIdle { assertEquals(listOf(Appearance.Light, Appearance.System), chosen) }
  }

  @Test fun connectedAssistantsPermissionsAndConnectionInstructionsEachOpen() {
    show()
    tap("Connected assistants")
    tap("Permissions")
    tap("How to connect an assistant")
    tap("Back")
    compose.runOnIdle {
      assertEquals(listOf(1, 1, 1, 1), listOf(assistants, permissions, instructions, back))
    }
  }

  @Test fun withoutAnAssistantServiceTheConnectionRowsAreLeftOut() {
    show(canConnect = false)
    compose.onNodeWithText("Connected assistants").assertDoesNotExist()
    compose.onNodeWithText("How to connect an assistant").assertDoesNotExist()
    compose.onNodeWithText("Permissions").performScrollTo().assertIsDisplayed()
  }

  @Test fun aboutShowsTheVersionAndOpensEachLink() {
    show()
    compose.onNodeWithText("Version 1.2.3").performScrollTo().assertIsDisplayed()
    tap("Privacy policy")
    tap("Terms of use")
    tap("Help")
    tap("Report a problem")
    compose.runOnIdle {
      assertEquals(
        listOf(
          "https://alarm.example/privacy",
          "https://alarm.example/terms",
          "https://alarm.example/help",
          "https://alarm.example/report",
        ),
        opened,
      )
    }
  }

  @Test fun aLinkThisBuildHasNoAddressForIsLeftOut() {
    show(links = links.copy(privacy = "", report = ""))
    compose.onNodeWithText("Privacy policy").assertDoesNotExist()
    compose.onNodeWithText("Report a problem").assertDoesNotExist()
    tap("Terms of use")
    tap("Help")
    compose.runOnIdle {
      assertEquals(listOf("https://alarm.example/terms", "https://alarm.example/help"), opened)
    }
  }
}
