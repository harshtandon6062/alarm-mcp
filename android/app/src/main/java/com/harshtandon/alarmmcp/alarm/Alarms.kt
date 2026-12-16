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
  private val receiptStore: ReceiptStore,
) {
  constructor(
    context: Context
  ) : this(AlarmStore(context.filesDir), AlarmScheduler(context), ReceiptStore(context.filesDir))

  private val state = MutableStateFlow(store.read().sortedBy { it.scheduledAt })

  /** Current alarms, soonest first. */
  val current: StateFlow<List<Alarm>> = state.asStateFlow()

  private val exactAlarms = MutableStateFlow(scheduler.canScheduleExactAlarms())

  /** Whether Android lets alarms be scheduled, as of the last [refreshExactAlarmAccess]. */
  val canScheduleExactAlarms: StateFlow<Boolean> = exactAlarms.asStateFlow()

  /**
   * Call when exact alarm access may have changed. Android drops every scheduled ring when the
   * person withdraws access, so this schedules future alarms again once access returns. Scheduling
   * an alarm twice replaces its ring. Alarms that came due in the meantime stay silent. Requests
   * already refused for missing access are not in the list, so they stay refused.
   */
  @Synchronized
  fun refreshExactAlarmAccess() {
    exactAlarms.value = scheduler.canScheduleExactAlarms() && scheduleFutureAlarms()
  }

  /** Returns false if the person withdrew access partway through. */
  private fun scheduleFutureAlarms(): Boolean {
    val now = Instant.now()
    return try {
      state.value.filter { it.scheduledAt.isAfter(now) }.forEach(scheduler::schedule)
      true
    } catch (_: SecurityException) {
      false
    }
  }

  private val receipts = receiptStore.read().associateByTo(mutableMapOf()) { it.alarmId }

  init {
    // The app can stop after saving an alarm but before saving its receipt.
    val missing = state.value.filter { it.id !in receipts }.mapNotNull(::receiptFor)
    if (missing.isNotEmpty()) keep(missing)
  }

  fun save(scheduledAt: Instant): SaveResult =
    schedule(Alarm(id = UUID.randomUUID().toString(), scheduledAt = scheduledAt))

  /**
   * Applies an assistant's request once. A repeat gets the first receipt, even after the alarm is
   * gone. Returns null when the alarm's time has passed.
   */
  @Synchronized
  internal fun answer(request: Alarm): Receipt? {
    val requestId = checkNotNull(request.requestId)
    receipts[request.id]?.let {
      check(it.requestId == requestId)
      return it
    }
    val receipt =
      when (val result = schedule(request)) {
        is SaveResult.Saved -> Receipt(requestId, request.id, result.alarm.appliedAt)
        SaveResult.ExactAlarmAccessRequired -> Receipt(requestId, request.id, appliedAt = null)
        SaveResult.NotInFuture -> return null
      }
    keep(listOf(receipt))
    return receipt
  }

  /** Receipts the Worker may not have, including those for alarms that are gone. */
  @Synchronized
  internal fun undelivered(): List<Receipt> = receipts.values.filterNot { it.delivered }

  @Synchronized
  internal fun markDelivered(receipt: Receipt) {
    if (receipts[receipt.alarmId]?.delivered == false) keep(listOf(receipt.copy(delivered = true)))
  }

  private fun receiptFor(alarm: Alarm): Receipt? =
    alarm.requestId?.let { Receipt(it, alarm.id, alarm.appliedAt) }

  private fun keep(added: List<Receipt>) {
    added.associateByTo(receipts) { it.alarmId }
    receiptStore.write(receipts.values)
  }

  @Synchronized
  private fun schedule(alarm: Alarm): SaveResult {
    val scheduledAt = alarm.scheduledAt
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
