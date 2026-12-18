package com.harshtandon.alarmmcp

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Alarms
import com.harshtandon.alarmmcp.alarm.SaveResult
import com.harshtandon.alarmmcp.ringing.TestPhone
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertTextContains
import org.junit.runner.RunWith

/**
 * Creating and editing alarms from the main screen. Expects an en-US device. The phone's zone is
 * set so that it is about noon, which keeps "today" and "tomorrow" away from midnight.
 */
@RunWith(AndroidJUnit4::class)
class CreateAndEditAlarmTest {
  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()
  @get:Rule val testName = TestName()

  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alarmManager = context.getSystemService(AlarmManager::class.java)
  private val originalZone = ZoneId.systemDefault()
  private val noonOffset = 12 - Instant.now().atZone(ZoneOffset.UTC).hour

  @Before
  fun setUpPhone() {
    if (Build.VERSION.SDK_INT >= 31) {
      shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
    }
    if (Build.VERSION.SDK_INT >= 33) {
      shell("pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
    }
    // PROBE: offset-zero probes swap the zone ID without moving the clock, as at 12:xx UTC.
    setPhoneZone(if (testName.methodName.startsWith("probeZero")) "Etc/GMT+0" else zoneAtOffset(noonOffset))
  }

  @After
  fun restorePhone() {
    shell("settings delete system time_12_24")
    setPhoneZone(originalZone.id)
  }

  @Test
  fun aTimeStillAheadIsSetForTodayAndAPassedTimeRollsForwardToTomorrow() {
    openNewAlarm()

    typeTime("11", "30", "PM")
    dateButton("Today", LocalDate.now()).assertIsDisplayed()

    enterTime("1", "30", "AM")
    dateButton("Tomorrow", LocalDate.now().plusDays(1)).assertIsDisplayed()

    save()
    assertNextAlarm(LocalDate.now().plusDays(1).atTime(1, 30))
  }

  @Test
  fun theClockDialSetsTheTimeInThe12HourClock() {
    openNewAlarm()

    tapDial("7 o'clock")
    tapDial("25 minutes")
    composeRule.onNodeWithText("PM").performClick()

    save()
    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed()
    assertNextAlarm(LocalDate.now().atTime(19, 25))
  }

  @Test
  fun theClockDialAndKeyboardFollowThe24HourClock() {
    // As when the person leaves for Android's settings and comes back.
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    shell("settings put system time_12_24 24")
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    openNewAlarm()

    tapDial("19 hours")
    tapDial("25 minutes")
    dateButton("Today", LocalDate.now()).assertIsDisplayed()
    typeTime("21", "40", period = null)

    save()
    composeRule.onNodeWithText("21:40").assertIsDisplayed()
    assertNextAlarm(LocalDate.now().atTime(21, 40))
  }

  @Test
  fun anOptionalLabelIsShownWithItsAlarm() {
    openNewAlarm()
    typeTime("7", "25", "PM")
    labelField().performScrollTo().performTextReplacement("Leave for the airport")

    save()

    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed()
    composeRule.onNodeWithText("Leave for the airport").assertIsDisplayed()
  }

  @Test
  fun aLabelOver100CharactersMustBeShortenedBeforeSaving() {
    openNewAlarm()
    typeTime("7", "25", "PM")
    labelField().performScrollTo().performTextReplacement("a".repeat(101))

    save()
    composeRule.onNodeWithText("Use 100 characters or fewer.").assertExists()
    assertNull(alarmManager.nextAlarmClock)

    labelField().performTextReplacement("a".repeat(100))
    save()
    assertNextAlarm(LocalDate.now().atTime(19, 25))
  }

  @Test
  fun theEmptyListSaysHowToAddAnAlarmOrConnectAnAssistant() {
    composeRule.onNodeWithText("No alarms yet. Tap + to add one.").assertIsDisplayed()
    composeRule
      .onNodeWithText("You can also connect an assistant to set alarms for you.")
      .assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Add alarm").assertIsDisplayed()
  }

  @Test
  fun alarmsAreListedBySoonestRingWithTheirDayAndTheTimeUntilTheNextOne() {
    waitForAFreshMinute()
    val thisMinute = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
    val today = thisMinute.toLocalDate()
    haveAlarm(today.plusDays(3).atTime(6, 0), "Flight")
    haveAlarm(today.plusDays(1).atTime(7, 0), "Breakfast")
    haveAlarm(thisMinute.plusHours(2).plusMinutes(5), "Standup")

    composeRule.onNodeWithText("Next alarm in 2 hours, 5 minutes").assertIsDisplayed()
    composeRule.onNodeWithText("Today · ${weekdayAndDate(today)}").assertIsDisplayed()
    composeRule.onNodeWithText("Tomorrow · ${weekdayAndDate(today.plusDays(1))}").assertIsDisplayed()
    composeRule.onNodeWithText(weekdayAndDate(today.plusDays(3))).assertIsDisplayed()
    val tops =
      listOf("Standup", "Breakfast", "Flight").map {
        composeRule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top
      }
    assertEquals(tops.sorted(), tops)
  }

  @Test
  fun theAddButtonStaysPutAndNeverHidesTheLastAlarm() {
    val start = LocalDate.now().plusDays(1).atTime(6, 0)
    repeat(15) { haveAlarm(start.plusMinutes(it * 10L), "Alarm ${it + 1}") }
    val add = composeRule.onNodeWithContentDescription("Add alarm")
    val before = add.fetchSemanticsNode().boundsInRoot

    composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Alarm 15"))

    val after = add.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertEquals(before, after)
    composeRule.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp() }
    val lastRow = composeRule.onNodeWithText("Alarm 15").fetchSemanticsNode().boundsInRoot
    assertTrue("The last alarm is under the add button", lastRow.bottom <= after.top)
  }

  @Test
  fun savingConfirmsHowLongUntilTheAlarmRings() {
    waitForAFreshMinute()
    openNewAlarm()
    val at = LocalTime.now().plusHours(3).plusMinutes(20)
    typeTime(at.format(DateTimeFormatter.ofPattern("h")), "${at.minute}", "PM")

    save()

    composeRule.onNodeWithText("Alarm set for 3 hours, 20 minutes from now").assertIsDisplayed()
  }

  @Test
  fun changingThePhoneZoneMovesTheLocalTimeAndKeepsTheRingingInstant() {
    val at = LocalDate.now().atTime(19, 25)
    haveAlarm(at)
    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed()
    val ringsAt = alarmManager.nextAlarmClock?.triggerTime

    setPhoneZone(zoneAtOffset(noonOffset + 2))

    composeRule.waitUntil(10_000) { composeRule.onNodeWithText("9:25 PM").isDisplayed() }
    assertEquals(ringsAt, alarmManager.nextAlarmClock?.triggerTime)
  }

  @Test
  fun anEditorLeftOpenAcrossAZoneChangeKeepsTheRingingInstant() {
    haveAlarm(LocalDate.now().atTime(19, 25), "Call home")
    val ringsAt = alarmManager.nextAlarmClock?.triggerTime
    composeRule.onNodeWithText("7:25 PM").performClick()
    useKeyboard()

    setPhoneZone(zoneAtOffset(noonOffset + 2))

    composeRule.waitUntil(10_000) {
      composeRule.onNode(hasContentDescription("for hour") and hasText("09")).isDisplayed()
    }
    save()
    composeRule.onNodeWithText("9:25 PM").assertIsDisplayed()
    assertEquals(ringsAt, alarmManager.nextAlarmClock?.triggerTime)
  }

  @Test
  fun tappingAnAlarmEditsItInPlace() {
    val tomorrow = LocalDate.now().plusDays(1)
    haveAlarm(tomorrow.atTime(6, 30), "Gym")

    composeRule.onNodeWithText("6:30 AM").performClick()
    composeRule.onNodeWithText("Edit alarm").assertIsDisplayed()
    dateButton("Tomorrow", tomorrow).assertExists()
    typeTime("7", "15", "AM")
    labelField("Gym").performScrollTo().performTextReplacement("Swim")
    save()

    composeRule.onNodeWithText("7:15 AM").assertIsDisplayed()
    composeRule.onNodeWithText("Swim").assertIsDisplayed()
    composeRule.onNodeWithText("6:30 AM").assertDoesNotExist()
    composeRule.onNodeWithText("Gym").assertDoesNotExist()
    assertNextAlarm(tomorrow.atTime(7, 15))
  }

  @Test
  fun aRepeatedRequestDoesNotUndoAManualEdit() {
    val tomorrow = LocalDate.now().plusDays(1)
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    val request =
      Alarm(
        id = "a1",
        scheduledAt = tomorrow.atTime(6, 30).atZone(ZoneId.systemDefault()).toInstant(),
        label = "Airport",
        requestId = "r1",
        createdBy = "g1",
      )
    val receipt = alarms.answer(request)

    composeRule.onNodeWithText("6:30 AM").performClick()
    typeTime("7", "15", "AM")
    save()

    assertEquals(receipt, alarms.answer(request))
    composeRule.onNodeWithText("6:30 AM").assertDoesNotExist()
    composeRule.onNodeWithText("7:15 AM").assertIsDisplayed()
    composeRule.onNodeWithText("Airport").assertIsDisplayed()
    assertNextAlarm(tomorrow.atTime(7, 15))
    assertEquals(listOf("g1"), alarms.current.value.map { it.createdBy })
  }

  @Test
  fun cancellingLeavesAnAlarmAsItWas() {
    val tomorrow = LocalDate.now().plusDays(1)
    haveAlarm(tomorrow.atTime(6, 30), "Gym")

    composeRule.onNodeWithText("6:30 AM").performClick()
    typeTime("7", "15", "AM")
    composeRule.onNodeWithText("Cancel").performClick()

    composeRule.onNodeWithText("6:30 AM").assertIsDisplayed()
    assertNextAlarm(tomorrow.atTime(6, 30))
  }

  @Test
  fun anUnsavedAlarmSurvivesTheScreenBeingRecreated() {
    openNewAlarm()
    typeTime("7", "25", "PM")
    labelField().performScrollTo().performTextReplacement("Leave for the airport")

    composeRule.activityRule.scenario.recreate()

    save()
    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed()
    composeRule.onNodeWithText("Leave for the airport").assertIsDisplayed()
    assertNextAlarm(LocalDate.now().atTime(19, 25))
  }

  // PROBE ONLY, not for merging: each check is on its own line so a failure's line says which one.
  private fun recreateProbe() {
    openNewAlarm()
    typeTime("7", "25", "PM")
    labelField().performScrollTo().performTextReplacement("Leave for the airport")
    composeRule.activityRule.scenario.recreate()
    composeRule.onNodeWithContentDescription("for hour").assertTextContains("07") // P2 hour kept
    composeRule.onNodeWithText("Save").assertIsEnabled() // P3 save allowed
    composeRule.onNodeWithText("Save").assertIsDisplayed() // P4 save visible
    save()
    composeRule.onAllNodesWithText("Save").assertCountEquals(0) // P5 editor closed
    assertNextAlarm(LocalDate.now().atTime(19, 25)) // P6 saved and registered
    composeRule.onNodeWithText("7:25 PM").assertExists() // P7 listed
    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed() // P8 shown at once
  }

  @Test fun probeZero1() = recreateProbe()

  @Test fun probeZero2() = recreateProbe()

  @Test fun probeZero3() = recreateProbe()

  @Test fun probeZero4() = recreateProbe()

  @Test fun probeZero5() = recreateProbe()

  @Test fun probeZero6() = recreateProbe()

  @Test fun probeNoon1() = recreateProbe()

  @Test fun probeNoon2() = recreateProbe()

  @Test fun probeNoon3() = recreateProbe()

  @Test fun probeNoon4() = recreateProbe()

  @Test
  fun anAlarmIsStillListedWithItsLabelAfterTheAppRestarts() {
    haveAlarm(LocalDate.now().atTime(19, 25), "Leave for the airport")

    val afterRestart = Alarms(context).current.value.single()

    assertEquals("Leave for the airport", afterRestart.label)
  }

  @Test
  fun aSnoozedAlarmIsListedAndCountedDownByItsNextRing() {
    waitForAFreshMinute()
    haveAlarm(LocalDateTime.now().plusHours(2), "Standup")
    haveAlarm(LocalDate.now().plusDays(1).atTime(7, 0), "Breakfast")

    val ringsAt = snooze("Breakfast")

    composeRule.onNodeWithText("Next alarm in 10 minutes").assertIsDisplayed()
    composeRule.onNodeWithText(clockTime(ringsAt)).assertIsDisplayed()
    composeRule.onNodeWithText("7:00 AM").assertDoesNotExist()
    val tops =
      listOf("Breakfast", "Standup").map {
        composeRule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top
      }
    assertEquals(tops.sorted(), tops)
  }

  @Test
  fun renamingASnoozedAlarmKeepsItsSnoozeAndItsOwnTime() {
    val ownTime = LocalDate.now().plusDays(1).atTime(7, 0)
    haveAlarm(ownTime, "Breakfast")
    val ringsAt = snooze("Breakfast")

    composeRule.onNodeWithText("Breakfast").performClick()
    useKeyboard()
    assertEditorShows(ringsAt)
    labelField("Breakfast").performScrollTo().performTextReplacement("Brunch")
    save()

    composeRule.onNodeWithText("Brunch").assertIsDisplayed()
    composeRule.onNodeWithText(clockTime(ringsAt)).assertIsDisplayed()
    composeRule.onNodeWithText("Snoozed").assertIsDisplayed()
    assertEquals(ringsAt.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    assertEquals(
      ownTime.atZone(ZoneId.systemDefault()).toInstant(),
      alarms.current.value.single().scheduledAt,
    )
  }

  @Test
  fun aNewTimeForASnoozedAlarmReplacesTheSnooze() {
    haveAlarm(LocalDate.now().plusDays(1).atTime(7, 0), "Breakfast")
    snooze("Breakfast")

    composeRule.onNodeWithText("Breakfast").performClick()
    typeTime("7", "25", "PM")
    save()

    composeRule.onNodeWithText("7:25 PM").assertIsDisplayed()
    composeRule.onNodeWithText("Snoozed").assertDoesNotExist()
    assertNextAlarm(LocalDate.now().atTime(19, 25))
  }

  /** By the time the person presses Snooze, the alarm's own time has passed. */
  @Test
  fun anUntouchedEditorFollowsAnAlarmThatRingsAndIsSnoozed() {
    haveAlarm(LocalDateTime.now().plusSeconds(10), "Breakfast")
    composeRule.onNodeWithText("Breakfast").performClick()
    useKeyboard()

    val phone = TestPhone(context)
    phone.waitForText("Snooze", 30_000).click()
    phone.waitUntil("the alarm is snoozed") { alarmManager.nextAlarmClock != null }
    check(phone.device.wait(Until.gone(By.text("Snooze")), 10_000)) { "Still ringing" }

    val ringsAt = Instant.ofEpochMilli(checkNotNull(alarmManager.nextAlarmClock).triggerTime)
    composeRule.waitUntil(10_000) { composeRule.onNode(hourField(ringsAt)).isDisplayed() }
    assertEditorShows(ringsAt)
    save()
    assertEquals(ringsAt.toEpochMilli(), alarmManager.nextAlarmClock?.triggerTime)
  }

  /** Reaches Android's limit on registered alarms, which makes it refuse the edit. */
  @Test
  fun anEditAndroidRefusesSaysSoAndLeavesTheAlarmSet() {
    val tomorrow = LocalDate.now().plusDays(1)
    haveAlarm(tomorrow.atTime(6, 30), "Gym")
    composeRule.onNodeWithText("6:30 AM").performClick()
    typeTime("7", "15", "AM")

    TestPhone(context).whileAndroidRefusesNewAlarms {
      save()
      composeRule
        .onNodeWithText("Android could not schedule this alarm. Try saving it again later.")
        .assertExists()
      assertNextAlarm(tomorrow.atTime(6, 30))
    }

    composeRule.onNodeWithText("Cancel").performClick()
    composeRule.onNodeWithText("6:30 AM").assertIsDisplayed()
    composeRule.onNodeWithText("Gym").assertIsDisplayed()
  }

  /** Adds an alarm through the same list the app shows, to keep setup short. */
  private fun haveAlarm(local: LocalDateTime, label: String? = null) {
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    val result = alarms.save(local.atZone(ZoneId.systemDefault()).toInstant(), label)
    check(result is SaveResult.Saved) { "Could not add an alarm: $result" }
    composeRule.waitForIdle()
  }

  /** Snoozes an alarm as the ringing screen does and returns its next ring. */
  private fun snooze(label: String): Instant {
    val alarms = (context.applicationContext as AgentAlarmApplication).alarms
    val id = alarms.current.value.single { it.label == label }.id
    check(alarms.snooze(setOf(id)) == setOf(id)) { "Could not snooze $label" }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Snoozed").assertIsDisplayed()
    return Instant.ofEpochMilli(checkNotNull(alarmManager.nextAlarmClock).triggerTime)
  }

  private fun clockTime(instant: Instant): String =
    instant.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))

  private fun assertEditorShows(instant: Instant) {
    composeRule.onNode(hourField(instant)).assertIsDisplayed()
    // The time picker shows a button in place of the field that is not being typed in.
    val minute = instant.atZone(ZoneId.systemDefault()).minute
    composeRule.onNodeWithContentDescription("$minute minutes").assertIsDisplayed()
  }

  private fun hourField(instant: Instant): SemanticsMatcher {
    val hour = instant.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("hh"))
    return hasContentDescription("for hour") and hasText(hour)
  }

  /** Leaves time for a check that counts minutes before the clock moves to the next one. */
  private fun waitForAFreshMinute() {
    val second = LocalTime.now().second
    if (second > 40) SystemClock.sleep((61L - second) * 1_000)
  }

  private fun labelField(text: String = "Label (optional)") =
    composeRule.onNode(hasSetTextAction() and hasText(text))

  private fun openNewAlarm() {
    composeRule.onNodeWithContentDescription("Add alarm").performClick()
  }

  private fun save() {
    composeRule.onNodeWithText("Save").performClick()
    composeRule.waitForIdle()
  }

  private fun typeTime(hour: String, minute: String, period: String?) {
    useKeyboard()
    enterTime(hour, minute, period)
  }

  private fun enterTime(hour: String, minute: String, period: String?) {
    composeRule.onNodeWithContentDescription("for hour").performTextReplacement(hour)
    composeRule.onNodeWithContentDescription("for minutes").performTextReplacement(minute)
    if (period != null) composeRule.onNodeWithText(period).performClick()
  }

  /** The dial moves on to minutes a moment after the person picks an hour. */
  private fun tapDial(number: String) {
    val node = composeRule.onNodeWithContentDescription(number)
    composeRule.waitUntil(5_000) { node.isDisplayed() }
    node.performClick()
  }

  private fun useKeyboard() {
    composeRule
      .onNodeWithContentDescription("Switch to text input mode for the time input")
      .performClick()
  }

  private fun dateButton(day: String, date: LocalDate) =
    composeRule.onNodeWithContentDescription("Choose date, $day · ${weekdayAndDate(date)}")

  private fun weekdayAndDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))

  private fun assertNextAlarm(local: LocalDateTime) {
    val expected = local.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    assertEquals(expected, alarmManager.nextAlarmClock?.triggerTime)
  }

  private fun setPhoneZone(id: String) {
    shell("cmd alarm set-timezone $id")
    composeRule.waitUntil(10_000) { ZoneId.systemDefault() == ZoneId.of(id) }
    // The screen learns the new zone from the zone-changed broadcast, which a slow phone can still
    // have queued. Wait until it has been delivered so the screen shows times in the new zone.
    shell("am wait-for-broadcast-barrier")
    composeRule.waitForIdle()
  }

  /** Etc zone names invert the sign, so Etc/GMT-5 is five hours ahead of UTC. */
  private fun zoneAtOffset(hours: Int): String =
    if (hours > 0) "Etc/GMT-$hours" else "Etc/GMT+${-hours}"

  private fun shell(command: String): String =
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).let {
      ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }
}
