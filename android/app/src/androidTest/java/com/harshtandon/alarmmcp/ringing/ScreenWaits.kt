package com.harshtandon.alarmmcp.ringing

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2

/**
 * Waits until [text] is on screen, letting Compose draw new frames meanwhile (#61).
 *
 * The compose test rule draws the frames of every window in the app, the ringing screen included,
 * and only while the test is calling the rule. A plain UiAutomator wait leaves the ringing screen
 * on its first frame, so an alarm that starts ringing after it opened would never be shown.
 */
fun ComposeTestRule.waitForText(phone: TestPhone, text: String, timeoutMillis: Long = 15_000): UiObject2 {
  waitUntil("\"$text\" is shown", timeoutMillis) { phone.device.hasObject(By.text(text)) }
  return checkNotNull(phone.device.findObject(By.text(text))) { "\"$text\" is not shown" }
}
