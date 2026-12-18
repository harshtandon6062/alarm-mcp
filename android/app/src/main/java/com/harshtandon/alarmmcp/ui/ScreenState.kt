package com.harshtandon.alarmmcp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/** Shows the latest value of app state that background work may change, while the screen is started. */
@Composable
fun <T> StateFlow<T>.collectOnMainThread(): State<T> = collectAsStateWithLifecycle()
