package com.harshtandon.alarmmcp.ui

import android.os.Looper
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Background work such as delivery changes the app's alarms while a screen shows them. A screen
 * that recomposed on that background thread raced the main thread closing it, and crashed (#51).
 */
class ScreenStateTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aChangeFromBackgroundWorkIsShownWithoutUpdatingTheScreenOffTheMainThread() {
    val shared = MutableStateFlow("Before")
    val appliedOn = CopyOnWriteArrayList<Thread>()
    compose.setContent {
      val value by shared.collectOnMainThread()
      SideEffect { appliedOn += Thread.currentThread() }
      Text(value)
    }
    compose.onNodeWithText("Before").assertExists()
    thread(name = "background work") { shared.value = "After" }.join()
    compose.onNodeWithText("After").assertExists()
    assertEquals(listOf(Looper.getMainLooper().thread), appliedOn.distinct())
  }
}
