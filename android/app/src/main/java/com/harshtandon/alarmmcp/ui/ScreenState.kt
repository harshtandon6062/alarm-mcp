package com.harshtandon.alarmmcp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow

/**
 * Shows the latest value of app state that background work may change, while the screen is started.
 *
 * Delivery changes the alarms on a WorkManager thread. `collectAsStateWithLifecycle` collects in the
 * composition's own context, which does not always move to the main thread: under the Compose test
 * rule it resumed on that background thread and recomposed the screen there while the main thread
 * was closing it (#51). Collecting on the main thread keeps every screen update there.
 */
@Composable
fun <T> StateFlow<T>.collectOnMainThread(): State<T> =
  collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
