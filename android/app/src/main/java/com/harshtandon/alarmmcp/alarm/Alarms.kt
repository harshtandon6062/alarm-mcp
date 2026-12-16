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

  private val receipts = receiptStore.read().associateByTo(mutableMapOf()) { it.alarmId }

  init {
    // The app can stop after saving an alarm but before saving its receipt.
    val missing = state.value.filter { it.id !in receipts }.mapNotNull(::receiptFor)
    if (missing.isNotEmpty()) keep(missing)
  }

  fun canScheduleExactAlarms(): Boolean = scheduler.canScheduleExactAlarms()

  fun save(scheduledAt: Instant, label: String? = null): SaveResult =
    schedule(Alarm(id = UUID.randomUUID().toString(), scheduledAt = scheduledAt, label = label))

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

  /**
   * Changes an alarm's time and label and keeps everything else about it, including the request that
   * created it. That request's receipt stays as it was, so a repeat cannot undo the edit.
   */
  @Synchronized
  fun edit(id: String, scheduledAt: Instant, label: String?): SaveResult {
    // The alarm may have rung and been dismissed while the person was editing it.
    val existing = find(id) ?: return save(scheduledAt, label)
    if (!scheduledAt.isAfter(Instant.now())) return SaveResult.NotInFuture
    if (!scheduler.canScheduleExactAlarms()) return SaveResult.ExactAlarmAccessRequired
    val edited = existing.copy(scheduledAt = scheduledAt, label = label)
    // Scheduling the same alarm again replaces its earlier ring.
    try {
      scheduler.schedule(edited)
    } catch (_: SecurityException) {
      return SaveResult.ExactAlarmAccessRequired
    }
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
