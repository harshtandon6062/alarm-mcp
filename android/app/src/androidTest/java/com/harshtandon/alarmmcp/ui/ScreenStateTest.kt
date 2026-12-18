package com.harshtandon.alarmmcp.ui

import android.os.Looper
import androidx.compose.material3.Text
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Background work, such as a delivery from Claude, changes the app's alarms off the main thread.
 * If a screen took that change on the background thread, the Compose test rule could recompose
 * and apply the screen there while the main thread was closing it (#51).
 */
class ScreenStateTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aChangeFromBackgroundWorkReachesTheScreenOnTheMainThread() {
    val shared = MutableStateFlow("Before")
    lateinit var shown: State<String>
    val appliedOn = CopyOnWriteArrayList<Thread>()
    val observer = Snapshot.registerApplyObserver { changed, _ ->
      if (changed.contains(shown)) appliedOn += Thread.currentThread()
    }
    try {
      compose.setContent {
        shown = shared.collectOnMainThread()
        Text(shown.value)
      }
      compose.onNodeWithText("Before").assertExists()

      thread(name = "background work") { shared.value = "After" }.join()

      compose.onNodeWithText("After").assertExists()
      assertEquals(listOf(Looper.getMainLooper().thread), appliedOn.distinct())
    } finally {
      observer.dispose()
    }
  }
}
