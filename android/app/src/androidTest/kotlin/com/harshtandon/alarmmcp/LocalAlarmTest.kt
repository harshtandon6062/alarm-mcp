package com.harshtandon.alarmmcp

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Observable behaviour of a local alarm on an emulator or phone with no account and no network
 * requirement. Expects an en-US device locale for date entry.
 */
@RunWith(AndroidJUnit4::class)
class LocalAlarmTest {
  private val composeRule = createAndroidComposeRule<MainActivity>()

  @get:Rule
  val rules: RuleChain =
    RuleChain.outerRule(
        if (Build.VERSION.SDK_INT >= 33) {
          GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          GrantPermissionRule.grant()
        }
      )
      .around(composeRule)

  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
  private val alarmManager = context.getSystemService(AlarmManager::class.java)

  @Test
  fun savingAFutureDateAndTimeSchedulesTheAlarmWithoutSigningIn() {
    allowExactAlarms()
    val date = LocalDate.now().plusDays(2)

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    chooseDate(date)
    chooseMorningTime(hour = 7, minute = 30)
    composeRule.onNodeWithText("Save").performClick()

    composeRule.waitForIdle()
    composeRule.onAllNodesWithText("7:30", substring = true).fetchSemanticsNodes().let {
      check(it.isNotEmpty()) { "Saved alarm time is not shown" }
    }
    val expected = date.atTime(LocalTime.of(7, 30)).atZone(ZoneId.systemDefault()).toInstant()
    assertEquals(expected.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
  }

  @Test
  fun aTimeThatHasPassedIsNotSaved() {
    allowExactAlarms()

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    chooseDate(LocalDate.now())
    chooseMorningTime(hour = 12, minute = 0)
    composeRule.onNodeWithText("Save").performClick()

    composeRule.onNodeWithText("Choose a time in the future.").assertExists()
    assertNull(alarmManager.nextAlarmClock)
  }

  /** Android denies exact alarm access to a fresh install, so this test leaves it untouched. */
  @Test
  fun missingExactAlarmAccessBlocksSavingUntilThePersonAllowsItInAndroidSettings() {
    assumeTrue(Build.VERSION.SDK_INT >= 33)
    check(!alarmManager.canScheduleExactAlarms()) { "Exact alarm access must start denied" }

    composeRule.onNodeWithContentDescription("Add alarm").performClick()
    composeRule.onNodeWithText("Save").performClick()

    composeRule.onNodeWithText("New alarm").assertExists()
    assertNull(alarmManager.nextAlarmClock)

    composeRule.onNodeWithText("Allow exact alarms").performClick()
    checkNotNull(device.wait(Until.findObject(By.pkg("com.android.settings")), 10_000)) {
      "Android settings did not open"
    }
    checkNotNull(device.wait(Until.findObject(By.checkable(true)), 10_000)).click()
    device.wait(Until.findObject(By.checked(true)), 10_000)
    device.pressBack()

    composeRule.waitUntil(10_000) {
      composeRule.onAllNodesWithText("Allow exact alarms").fetchSemanticsNodes().isEmpty()
    }
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("New alarm").assertDoesNotExist()
    assertNotNull(alarmManager.nextAlarmClock)
  }

  private fun chooseDate(date: LocalDate) {
    composeRule.onNodeWithContentDescription("Choose date").performClick()
    composeRule.onNodeWithContentDescription("Switch to text input mode").performClick()
    composeRule
      .onNode(hasSetTextAction() and hasText("Date", substring = true))
      .performTextReplacement(date.format(DateTimeFormatter.ofPattern("MMddyyyy")))
    composeRule.onNodeWithText("OK").performClick()
  }

  private fun chooseMorningTime(hour: Int, minute: Int) {
    composeRule.onNodeWithContentDescription("for hour").performTextReplacement("$hour")
    composeRule.onNodeWithContentDescription("for minutes").performTextReplacement("$minute")
    composeRule.onNodeWithText("AM").performClick()
  }

  private fun allowExactAlarms() {
    if (Build.VERSION.SDK_INT >= 31) {
      shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    }
  }

  private fun shell(command: String): String =
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let {
      ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }
}
