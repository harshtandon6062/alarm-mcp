package com.harshtandon.alarmmcp.alarm

import android.content.Context
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The phone's single local alarm list. It works offline and without an account. */
class Alarms internal constructor(
  private val store: AlarmStore,
  private val scheduler: AlarmScheduler,
) {
  constructor(context: Context) : this(AlarmStore(context.filesDir), AlarmScheduler(context))

  private val state = MutableStateFlow(store.read().sortedBy { it.scheduledAt })

  /** Current alarms, soonest first. */
  val current: StateFlow<List<Alarm>> = state.asStateFlow()

  @Synchronized
  fun save(scheduledAt: Instant): SaveResult {
    val alarm = Alarm(id = UUID.randomUUID().toString(), scheduledAt = scheduledAt)
    update(state.value + alarm)
    scheduler.schedule(alarm)
    return SaveResult.Saved(alarm)
  }

  private fun update(alarms: List<Alarm>) {
    val sorted = alarms.sortedBy { it.scheduledAt }
    store.write(sorted)
    state.value = sorted
  }
}

sealed interface SaveResult {
  data class Saved(val alarm: Alarm) : SaveResult
}
