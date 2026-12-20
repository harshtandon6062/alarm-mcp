package com.harshtandon.alarmmcp.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.harshtandon.alarmmcp.alarm.SaveResult
import org.junit.Rule
import org.junit.Test

/**
 * What the editor says when Android takes nothing. A refusal whose cause the app cannot tell names
 * what the person can check, without claiming a cause (Harsh, 20 December, #128).
 */
class EditorProblemTest {
  @get:Rule val compose = createComposeRule()

  private fun show(problem: SaveResult) =
    compose.setContent {
      AlarmEditor(
        alarm = null,
        problem = problem,
        onAllowExactAlarms = {},
        onSave = { _, _ -> },
        onDelete = {},
        onCancel = {},
      )
    }

  @Test
  fun aRefusalWithoutAKnownCauseSaysWhatToCheck() {
    show(SaveResult.SchedulingUnavailable)
    compose
      .onNodeWithText(
        "Couldn't schedule this alarm. Check alarm permissions or remove unused alarms and try again."
      )
      .assertExists()
    compose.onNodeWithText("Try saving it again later", substring = true).assertDoesNotExist()
  }

  @Test
  fun aFullPhoneSaysSo() {
    show(SaveResult.TooManyAlarms)
    compose
      .onNodeWithText("as many alarms as Android allows Agent Alarm", substring = true)
      .assertExists()
  }
}
