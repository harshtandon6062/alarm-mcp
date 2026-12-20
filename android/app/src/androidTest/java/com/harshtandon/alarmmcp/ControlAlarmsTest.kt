package com.harshtandon.alarmmcp

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.alarm.Outcome
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.RingingService
import com.harshtandon.alarmmcp.ringing.TestPhone
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Turning alarms off and on, deleting them and undoing that from the main screen. */
@RunWith(AndroidJUnit4::class)
class ControlAlarmsTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarmManager = context.getSystemService(AlarmManager::class.java)
  private val alarms
    get() = (context.applicationContext as AgentAlarmApplication).alarms

  private val phone = TestPhone(context)
  // A minute past two hours, so the list still says "2 hours" (or "2 hours, 1 minute") when the
  // phone's clock turns to the next minute while a slow phone sets the test up.
  private val soon = Instant.now().plus(121, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES)
  private val later = soon.plus(3, ChronoUnit.HOURS)

  @Before
  fun setUpPhone() {
    phone.allowAlarmsAndNotifications()
  }

  @Test
  fun theSwitchTurnsAnAlarmOffAndOnAndMovesItBelowTheOthers() {
    haveAlarm(soon, "Airport")
    haveAlarm(later, "Station")
    assertListed("Airport", "Station")
    composeRule.onNodeWithText("Next alarm in 2 hours", substring = true).assertExists()

    switch("Airport").assertIsOn().performClick()

    switch("Airport").assertIsOff()
    assertListed("Station", "Airport")
    assertNextRing(later)
    composeRule.onNodeWithText("Next alarm in 2 hours", substring = true).assertDoesNotExist()
    composeRule.onNodeWithText("Next alarm in", substring = true).assertIsDisplayed()

    switch("Station").performClick()
    assertNextRing(null)
    composeRule.onNodeWithText("Next alarm in", substring = true).assertDoesNotExist()

    switch("Airport").performClick()
    switch("Airport").assertIsOn()
    assertListed("Airport", "Station")
    assertNextRing(soon)
  }

  @Test
  fun swipingEitherWayDeletesAnAlarmAndUndoBringsItBack() {
    haveAlarm(soon, "Airport")
    haveAlarm(later, "Station")

    for ((times, swipe) in listOf<SemanticsNodeInteraction.() -> Unit>(
      { performTouchInput { swipeLeft() } },
      { performTouchInput { swipeRight() } },
    ).withIndex()) {
      composeRule.onNodeWithText("Airport").swipe()
      composeRule.waitUntil(5_000) { composeRule.onNodeWithText("Alarm deleted").isDisplayed() }
      composeRule.onNodeWithText("Airport").assertDoesNotExist()
      assertNextRing(later)

      composeRule.onNodeWithText("Undo").performClick()
      composeRule.waitUntil(5_000) { composeRule.onNodeWithText("Airport").isDisplayed() }
      assertListed("Airport", "Station")
      assertNextRing(soon)
      assertEquals(1 + 2 * (times + 1), alarms.current.value.first().revision)
    }
    assertEquals(emptyList<Any>(), alarms.recent.value)
  }

  @Test
  fun deletingInTheEditorOffersUndoEvenAfterTheScreenIsRecreated() {
    haveAlarm(soon, "Airport")
    composeRule.onNodeWithText("Airport").performClick()
    composeRule.onNodeWithContentDescription("Delete alarm").performClick()

    composeRule.onNodeWithText("Edit alarm").assertDoesNotExist()
    composeRule.onNodeWithText("Airport").assertDoesNotExist()
    assertNextRing(null)

    composeRule.activityRule.scenario.recreate()
    composeRule.waitUntil(5_000) { composeRule.onNodeWithText("Undo").isDisplayed() }
    composeRule.onNodeWithText("Undo").performClick()
    composeRule.onNodeWithText("Airport").assertIsDisplayed()
    assertNextRing(soon)
  }

  @Test
  fun theOfferToUndoEnds() {
    haveAlarm(soon, "Airport")
    composeRule.onNodeWithText("Airport").performTouchInput { swipeLeft() }
    composeRule.waitUntil(5_000) { composeRule.onNodeWithText("Undo").isDisplayed() }

    composeRule.waitUntil(20_000) {
      composeRule.onAllNodesWithText("Undo").fetchSemanticsNodes().isEmpty()
    }
    assertNull(alarms.deleted.value)
  }

  @Test
  fun undoAfterTheAlarmsTimeSaysItWasNotRestoredAndNeverRings() {
    haveAlarm(soon, "Airport")
    composeRule.onNodeWithText("Airport").performClick()
    composeRule.onNodeWithContentDescription("Delete alarm").performClick()
    try {
      phone.moveClockTo(soon)
      composeRule.onNodeWithText("Undo").performClick()

      composeRule.waitUntil(5_000) {
        composeRule
          .onNodeWithText("This alarm’s time has passed, so it was not restored.")
          .isDisplayed()
      }
      composeRule.onNodeWithText("Airport").assertDoesNotExist()
      assertNextRing(null)
      assertTrue(RingingService.ringing.value.isEmpty())
    } finally {
      phone.restoreClock()
    }
  }

  @Test
  fun editingADisabledAlarmKeepsItOff() {
    haveAlarm(soon, "Airport")
    switch("Airport").performClick()

    composeRule.onNodeWithText("Airport").performClick()
    composeRule
      .onNode(hasSetTextAction() and hasText("Airport"))
      .performScrollTo()
      .performTextReplacement("Station")
    composeRule.onNodeWithText("Save").performClick()

    composeRule.onNodeWithText("Changes saved. This alarm is still off.").assertIsDisplayed()
    switch("Station").assertIsOff()
    assertNextRing(null)
  }

  @Test
  fun anAlarmAndroidRefusesToScheduleStaysOffAndSaysSo() {
    haveAlarm(soon, "Airport")
    switch("Airport").performClick()

    // Android refuses because the app holds all the alarms it allows, so the notice says so (#145).
    phone.whileAndroidRefusesNewAlarms {
      switch("Airport").performClick()
      composeRule
        .onNodeWithText(
          "This alarm is still off because your phone already has as many alarms as Android " +
            "allows Agent Alarm. Delete alarms you no longer need first."
        )
        .assertIsDisplayed()
    }
    switch("Airport").assertIsOff()
    assertNextRing(null)
  }

  /** With the app open its clock notices. With it closed only Android's silent broadcast can. */
  @Test
  fun aDisabledAlarmIsSkippedSilentlyWithTheAppOpenOrClosed() {
    haveAlarm(soon, "Airport")
    haveAlarm(later, "Station")
    listOf("Airport", "Station").forEach { switch(it).performClick() }
    try {
      phone.moveClockTo(soon)
      composeRule.waitUntil(10_000) { alarms.recent.value.size == 1 }
      composeRule.onNodeWithText("Airport").assertDoesNotExist()

      composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
      // Android may wait up to ten minutes to deliver a silent broadcast.
      phone.moveClockTo(later.plus(11, ChronoUnit.MINUTES))
      // The outcome is recorded before the alarm leaves the list, so wait for both.
      phone.waitUntil("Android reports the second alarm") {
        alarms.recent.value.size == 2 && alarms.current.value.isEmpty()
      }

      assertEquals(listOf("Station", "Airport"), alarms.recent.value.map { it.label })
      assertTrue(alarms.recent.value.all { it.outcome == Outcome.Skipped })
      assertTrue(alarms.current.value.isEmpty())
      assertTrue(RingingService.ringing.value.isEmpty())
      val notifications = context.getSystemService(NotificationManager::class.java)
      assertEquals(0, notifications.activeNotifications.size)
    } finally {
      phone.restoreClock()
    }
  }

  @Test
  fun theControlsHaveNamesRoomToTapAndAnAlternativeToSwipingInLargeText() {
    haveAlarm(soon, "Leave for the airport")
    try {
      phone.shell("settings put system font_scale 2.0")
      composeRule.waitUntil(10_000) {
        context.resources.configuration.fontScale == 2f &&
          composeRule.onNodeWithText("Leave for the airport").isDisplayed()
      }
      switch("Leave for the airport").assertIsDisplayed().assertRoomToTap()

      val row = composeRule.onNodeWithText("Leave for the airport").fetchSemanticsNode()
      val delete = row.config[SemanticsActions.CustomActions].single { it.label == "Delete alarm" }
      composeRule.runOnUiThread { delete.action() }

      composeRule.waitUntil(5_000) { composeRule.onNodeWithText("Undo").isDisplayed() }
      assertNextRing(null)
      composeRule.onNodeWithText("Undo").assertRoomToTap().performClick()
      composeRule.onNodeWithText("Leave for the airport").assertIsDisplayed().performClick()
      composeRule
        .onNodeWithContentDescription("Delete alarm")
        .assertIsDisplayed()
        .assertRoomToTap()
    } finally {
      phone.shell("settings put system font_scale 1.0")
    }
  }

  private fun haveAlarm(at: Instant, label: String) {
    val result = alarms.save(at, label)
    check(result is SaveResult.Saved) { "Could not add an alarm: $result" }
    composeRule.waitForIdle()
  }

  private fun switch(label: String) =
    composeRule.onNode(hasContentDescription(label, substring = true) and isToggleable())

  /** The area that takes a tap, which can be larger than what is drawn. */
  private fun SemanticsNodeInteraction.assertRoomToTap() = apply {
    val bounds = fetchSemanticsNode().touchBoundsInRoot
    val least = 48 * context.resources.displayMetrics.density - 1
    assertTrue("Only $bounds takes a tap", bounds.width >= least && bounds.height >= least)
  }

  private fun assertListed(vararg labels: String) {
    val tops = labels.map { composeRule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
    assertEquals(tops.sorted(), tops)
  }

  private fun assertNextRing(at: Instant?) {
    composeRule.waitForIdle()
    assertEquals(at?.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
  }
}
