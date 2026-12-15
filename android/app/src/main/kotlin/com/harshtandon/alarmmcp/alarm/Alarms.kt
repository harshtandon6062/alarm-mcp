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

  fun canScheduleExactAlarms(): Boolean = scheduler.canScheduleExactAlarms()

  @Synchronized
  fun save(scheduledAt: Instant): SaveResult {
    if (!scheduledAt.isAfter(Instant.now())) return SaveResult.NotInFuture
    if (!scheduler.canScheduleExactAlarms()) return SaveResult.ExactAlarmAccessRequired
    val alarm = Alarm(id = UUID.randomUUID().toString(), scheduledAt = scheduledAt)
    // Schedule first so that a failure can never leave a listed alarm that will not ring.
    scheduler.schedule(alarm)
    update(state.value + alarm)
    return SaveResult.Saved(alarm)
  }

  fun find(id: String): Alarm? = state.value.firstOrNull { it.id == id }

  /** Removes alarms the person silenced while they were ringing. */
  @Synchronized
  fun dismiss(ids: Set<String>) {
    update(state.value.filterNot { it.id in ids })
  }

  private fun update(alarms: List<Alarm>) {
    val sorted = alarms.sortedBy { it.scheduledAt }
    store.write(sorted)
    state.value = sorted
  }
}

sealed interface SaveResult {
  data class Saved(val alarm: Alarm) : SaveResult

  data object NotInFuture : SaveResult

  data object ExactAlarmAccessRequired : SaveResult
}
