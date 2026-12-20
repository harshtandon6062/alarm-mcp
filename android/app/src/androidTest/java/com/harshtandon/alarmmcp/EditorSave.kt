package com.harshtandon.alarmmcp

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

/**
 * Presses the editor's Save and checks that it saved and closed the editor.
 *
 * Two tests each failed once with no alarm listed after Save (#71, #80), and the CI log keeps only
 * line numbers, so every way Save can fail to save stops on its own line here: Save disabled
 * because the time had passed, Save disabled for another reason, Android unable to schedule, Android
 * holding all the alarms it allows,
 * exact alarm access missing, and the editor still open with no message (a lost tap).
 */
internal fun ComposeTestRule.pressSaveExpectingANewAlarm(context: Context) {
  val save = onNodeWithText(context.getString(R.string.save))
  onNodeWithText(context.getString(R.string.time_not_in_future)).assertDoesNotExist()
  save.assertIsEnabled()
  save.performClick()
  waitForIdle()
  onNodeWithText(context.getString(R.string.scheduling_unavailable)).assertDoesNotExist()
  onNodeWithText(context.getString(R.string.too_many_alarms)).assertDoesNotExist()
  onNodeWithText(context.getString(R.string.exact_alarm_access_required)).assertDoesNotExist()
  onNodeWithText(context.getString(R.string.new_alarm)).assertDoesNotExist()
}
