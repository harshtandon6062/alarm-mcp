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

  fun save(scheduledAt: Instant): SaveResult =
    schedule(Alarm(id = UUID.randomUUID().toString(), scheduledAt = scheduledAt))

  @Synchronized
  internal fun schedule(alarm: Alarm): SaveResult {
    val scheduledAt = alarm.scheduledAt
    find(alarm.id)?.let { existing ->
      check(existing.requestId == alarm.requestId && existing.createdBy == alarm.createdBy)
      return SaveResult.Saved(existing)
    }
    if (!scheduledAt.isAfter(Instant.now())) return SaveResult.NotInFuture
    if (!scheduler.canScheduleExactAlarms()) return SaveResult.ExactAlarmAccessRequired
    // Schedule first so that a failure can never leave a listed alarm that will not ring.
    val saved = if (alarm.requestId != null) alarm.copy(appliedAt = Instant.now()) else alarm
    if (saved.appliedAt?.isBefore(scheduledAt) == false) return SaveResult.NotInFuture
    try {
      scheduler.schedule(saved)
    } catch (_: SecurityException) {
      return SaveResult.ExactAlarmAccessRequired
    }
    update(state.value + saved)
    return SaveResult.Saved(saved)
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
