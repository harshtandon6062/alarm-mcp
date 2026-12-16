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
  fun save(scheduledAt: Instant, label: String? = null): SaveResult {
    if (!scheduledAt.isAfter(Instant.now())) return SaveResult.NotInFuture
    if (!scheduler.canScheduleExactAlarms()) return SaveResult.ExactAlarmAccessRequired
    val alarm = Alarm(UUID.randomUUID().toString(), scheduledAt, label)
    // Schedule first so that a failure can never leave a listed alarm that will not ring.
    scheduler.schedule(alarm)
    update(state.value + alarm)
    return SaveResult.Saved(alarm)
  }

  /** Changes an alarm's time and label and keeps everything else about it. */
  @Synchronized
  fun edit(id: String, scheduledAt: Instant, label: String?): SaveResult {
    // The alarm may have rung and been dismissed while the person was editing it.
    val existing = find(id) ?: return save(scheduledAt, label)
    if (!scheduledAt.isAfter(Instant.now())) return SaveResult.NotInFuture
    if (!scheduler.canScheduleExactAlarms()) return SaveResult.ExactAlarmAccessRequired
    val edited = existing.copy(scheduledAt = scheduledAt, label = label)
    // Scheduling the same alarm again replaces its earlier ring.
    scheduler.schedule(edited)
    update(state.value.map { if (it.id == id) edited else it })
    return SaveResult.Saved(edited)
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
