package com.harshtandon.alarmmcp

import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.TestPhone
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Recent section and reusing an alarm from it. Expects an en-US device with the 12-hour clock.
 * The phone's zone is set so that it is about noon, which keeps "today" and "tomorrow" away from
 * midnight. Alarms end through the same calls the ringing screen and Android use.
 */
@RunWith(AndroidJUnit4::class)
class RecentAlarmsTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarms
    get() = (context.applicationContext as AgentAlarmApplication).alarms

  private val phone = TestPhone(context)
  private val originalZone = ZoneId.systemDefault()
  private val noonOffset = 12 - Instant.now().atZone(ZoneOffset.UTC).hour

  @Before
  fun setUpPhone() {
    phone.allowAlarmsAndNotifications()
    setPhoneZone(zoneAtOffset(noonOffset))
  }

  @After
  fun restorePhone() {
    setPhoneZone(originalZone.id)
  }

  @Test
  fun recentIsCollapsedAndSaysHowEachAlarmEndedButLeavesOutDeletions() {
    val soon = Instant.now().plus(121, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES)
    val dentist = haveAlarm(soon, "Dentist")
    alarms.setEnabled(dentist.id, false)
    try {
      phone.moveClockTo(soon.plusSeconds(60))
      composeRule.waitUntil(10_000) { alarms.recent.value.size == 1 }
    } finally {
      phone.restoreClock()
    }
    val airport = haveAlarm(localDay(2, 6, 30), "Airport")
    alarms.dismiss(setOf(airport.id))
    val station = haveAlarm(localDay(3, 7, 0), "Station")
    alarms.miss(setOf(station.id))
    val gym = haveAlarm(localDay(1, 8, 0), "Gym")
    alarms.delete(gym.id)
    composeRule.waitForIdle()

    composeRule.onNodeWithText("Recent").assertIsDisplayed()
    for (label in listOf("Dentist", "Airport", "Station", "Gym")) {
      composeRule.onNodeWithText(label).assertDoesNotExist()
    }

    composeRule.onNodeWithText("Recent").performClick()

    recentRow("Airport", "Completed", "6:30 AM").assertIsDisplayed()
    recentRow("Station", "Missed", "7:00 AM").assertIsDisplayed()
    recentRow("Dentist", "Skipped", clockTime(soon)).assertIsDisplayed()
    composeRule.onNodeWithText("Gym").assertDoesNotExist()

    composeRule.onNodeWithText("Recent").performClick()
    composeRule.onNodeWithText("Airport").assertDoesNotExist()
  }

  @Test
  fun reuseCopiesOnlyTheTimeAndLabelOntoTheNextDateAndWaitsForSave() {
    val original =
      Alarm(
        id = "assistant-airport",
        scheduledAt = localDay(2, 6, 30),
        label = "Airport",
        requestId = "request-airport",
        createdBy = "grant-1",
      )
    checkNotNull(alarms.answer(original)) { "Could not add the assistant's alarm" }
    alarms.dismiss(setOf(original.id))
    val history = alarms.recent.value
    // At about noon, 6:30 AM has passed today, so the next 6:30 AM is tomorrow.
    val tomorrow = LocalDate.now().plusDays(1)

    composeRule.onNodeWithText("Recent").performClick()
    reuse("Airport")

    composeRule.onNodeWithText("New alarm").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Delete alarm").assertDoesNotExist()
    composeRule.onNode(hasSetTextAction() and hasText("Airport")).assertExists()
    useKeyboard()
    composeRule.onNode(hourField("06")).assertIsDisplayed()
    composeRule.onNodeWithContentDescription("30 minutes").assertIsDisplayed()
    dateButton("Tomorrow", tomorrow).assertExists()
    assertEquals("Nothing is set before Save", emptyList<Alarm>(), alarms.current.value)

    composeRule.onNodeWithText("Cancel").performClick()
    composeRule.waitForIdle()
    assertEquals(emptyList<Alarm>(), alarms.current.value)
    assertEquals(history, alarms.recent.value)

    reuse("Airport")
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()

    val reused = alarms.current.value.single()
    assertEquals("Airport", reused.label)
    assertEquals(atLocal(tomorrow, 6, 30), reused.scheduledAt)
    assertNotEquals(original.id, reused.id)
    assertNull("The assistant's request stays behind", reused.requestId)
    assertEquals("user", reused.createdBy)
    assertEquals("user", reused.lastTimeChangedBy)
    assertEquals("The original stays in Recent", history, alarms.recent.value)
  }

  @Test
  fun reusingATimeStillAheadTodayKeepsTodayAndAnEmptyLabel() {
    val unlabeled = haveAlarm(localDay(3, 23, 30), null)
    alarms.miss(setOf(unlabeled.id))

    composeRule.onNodeWithText("Recent").performClick()
    composeRule.onNode(hasContentDescription("Reuse 11:30 PM")).performClick()

    composeRule.onNodeWithText("New alarm").assertIsDisplayed()
    useKeyboard()
    composeRule.onNode(hourField("11")).assertIsDisplayed()
    composeRule.onNodeWithContentDescription("30 minutes").assertIsDisplayed()
    dateButton("Today", LocalDate.now()).assertExists()
    composeRule.onNode(hasSetTextAction() and hasText("Label (optional)")).assertExists()

    // Saving failed once with an empty list (#80). The helper's lines tell why if it happens again.
    composeRule.pressSaveExpectingANewAlarm(context)

    val reused = alarms.current.value.single()
    assertEquals(atLocal(LocalDate.now(), 23, 30), reused.scheduledAt)
    assertNull(reused.label)
  }

  private fun haveAlarm(at: Instant, label: String?): Alarm {
    val result = alarms.save(at, label)
    check(result is SaveResult.Saved) { "Could not add an alarm: $result" }
    composeRule.waitForIdle()
    return result.alarm
  }

  /** The given time of day, [days] from today in the phone's zone. */
  private fun localDay(days: Long, hour: Int, minute: Int): Instant =
    atLocal(LocalDate.now().plusDays(days), hour, minute)

  private fun atLocal(date: LocalDate, hour: Int, minute: Int): Instant =
    date.atTime(LocalTime.of(hour, minute)).atZone(ZoneId.systemDefault()).toInstant()

  private fun recentRow(label: String, outcome: String, time: String) =
    composeRule.onNode(hasText(label) and hasText(outcome) and hasText(time))

  private fun reuse(label: String) {
    composeRule
      .onNode(
        hasContentDescription("Reuse", substring = true) and
          hasContentDescription(label, substring = true)
      )
      .performClick()
  }

  /** The hour is a field only while the time is typed. The dial shows it as a button. */
  private fun useKeyboard() {
    composeRule
      .onNodeWithContentDescription("Switch to text input mode for the time input")
      .performClick()
  }

  private fun hourField(hour: String): SemanticsMatcher =
    hasContentDescription("for hour") and hasText(hour)

  private fun dateButton(day: String, date: LocalDate) =
    composeRule.onNodeWithContentDescription(
      "Choose date, $day · ${date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))}"
    )

  private fun clockTime(instant: Instant): String =
    instant.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))

  private fun setPhoneZone(id: String) {
    phone.shell("cmd alarm set-timezone $id")
    composeRule.waitUntil(10_000) { ZoneId.systemDefault() == ZoneId.of(id) }
    // The screen learns the new zone from a broadcast that a slow phone can still have queued.
    phone.shell("am wait-for-broadcast-barrier")
    composeRule.waitForIdle()
  }

  /** Etc zone names invert the sign, so Etc/GMT-5 is five hours ahead of UTC. */
  private fun zoneAtOffset(hours: Int): String =
    if (hours > 0) "Etc/GMT-$hours" else "Etc/GMT+${-hours}"
}
