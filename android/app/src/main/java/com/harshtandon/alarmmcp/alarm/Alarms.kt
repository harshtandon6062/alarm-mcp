package com.harshtandon.alarmmcp.alarm

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The phone's single local alarm list. It works offline and without an account. */
class Alarms internal constructor(
  private val store: AlarmStore,
  private val recentStore: RecentStore,
  private val scheduler: AlarmScheduler,
  private val receiptStore: ReceiptStore,
) {
  constructor(
    context: Context
  ) : this(
    AlarmStore(context.filesDir),
    RecentStore(context.filesDir),
    AlarmScheduler(context),
    ReceiptStore(context.filesDir),
  )

  private val state = MutableStateFlow(store.read().sortedBy { it.nextRing })

  /** Current alarms, including snoozed ones, soonest ring first. */
  val current: StateFlow<List<Alarm>> = state.asStateFlow()

  private val recentState = MutableStateFlow(recentStore.read())

  /** Alarms that ended in the last seven days, latest first. Older ones go when the next one ends. */
  val recent: StateFlow<List<RecentAlarm>> = recentState.asStateFlow()

  private val receipts = receiptStore.read().associateByTo(mutableMapOf()) { it.alarmId }

  init {
    // The app can stop after saving an alarm but before saving its receipt.
    val missing = state.value.filter { it.id !in receipts }.mapNotNull(::receiptFor)
    if (missing.isNotEmpty()) keep(missing)
  }

  fun canScheduleExactAlarms(): Boolean = scheduler.canScheduleExactAlarms()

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

  /**
   * Postpones ringing alarms together by ten minutes. Returns false, leaving them unchanged, when
   * Android no longer allows exact alarms.
   */
  @Synchronized
  fun snooze(ids: Set<String>): Boolean {
    if (!scheduler.canScheduleExactAlarms()) return false
    val until = Instant.now().plus(SNOOZE).truncatedTo(ChronoUnit.MILLIS)
    val alarms = state.value.map { if (it.id in ids) it.copy(snoozedUntil = until) else it }
    alarms.filter { it.id in ids }.forEach(scheduler::schedule)
    update(alarms)
    return true
  }

  /** Moves alarms the person silenced while they were ringing to Recent. */
  fun dismiss(ids: Set<String>) = finish(ids, Outcome.Completed)

  /** Moves alarms that rang unattended to Recent. */
  fun miss(ids: Set<String>) = finish(ids, Outcome.Missed)

  @Synchronized
  private fun finish(ids: Set<String>, outcome: Outcome) {
    val now = Instant.now()
    val (finished, remaining) = state.value.partition { it.id in ids }
    val kept =
      recentState.value.filter { it.id !in ids && it.endedAt.isAfter(now.minus(KEEP_RECENT)) }
    val recent = finished.map { RecentAlarm(it.id, it.scheduledAt, it.label, outcome, now) } + kept
    // Record the outcome first so that a failure can never lose the alarm from both lists.
    recentStore.write(recent)
    recentState.value = recent
    update(remaining)
  }

  private fun update(alarms: List<Alarm>) {
    val sorted = alarms.sortedBy { it.nextRing }
    store.write(sorted)
    state.value = sorted
  }

  private companion object {
    val SNOOZE: Duration = Duration.ofMinutes(10)
    val KEEP_RECENT: Duration = Duration.ofDays(7)
  }
}

sealed interface SaveResult {
  data class Saved(val alarm: Alarm) : SaveResult

  data object NotInFuture : SaveResult

  data object ExactAlarmAccessRequired : SaveResult
}
