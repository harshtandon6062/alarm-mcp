package com.harshtandon.alarmmcp.alarm

import android.content.Context
import android.util.Log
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
  private val cancellationStore: CancellationStore? = null,
  private val updateStore: UpdateStore? = null,
  private val outcomeStore: OutcomeStore? = null,
  private val now: () -> Instant = Instant::now,
) {
  constructor(
    context: Context
  ) : this(
    AlarmStore(context.filesDir),
    RecentStore(context.filesDir),
    AndroidAlarmScheduler(context),
    ReceiptStore(context.filesDir),
    CancellationStore(context.filesDir),
    UpdateStore(context.filesDir),
    OutcomeStore(context.filesDir),
  )

  private val state = MutableStateFlow<List<Alarm>>(emptyList())
  private val registering = mutableMapOf<String, Alarm>()

  // Saved alarms whose new ring may not have reached Android because the app stopped first.
  private val rescheduling = mutableSetOf<String>()

  /** Current alarms, including snoozed ones, soonest ring first. Disabled ones come last. */
  val current: StateFlow<List<Alarm>> = state.asStateFlow()

  // A permission grant can start the process after Android has discarded every alarm.
  // Only completed registrations need restoring. Interrupted ones go through answer or schedule.
  private val restore = mutableSetOf<String>()
  private val exactAlarms = MutableStateFlow(false)

  /** Whether Android lets alarms be scheduled, as of the last [refreshExactAlarmAccess]. */
  val canScheduleExactAlarms: StateFlow<Boolean> = exactAlarms.asStateFlow()

  private val recentState = MutableStateFlow(recentStore.read())

  /**
   * Alarms that ended in the last seven days, latest first. Older ones go when the app opens, when
   * another alarm ends and when [dropExpiredRecent] runs.
   */
  val recent: StateFlow<List<RecentAlarm>> = recentState.asStateFlow()

  // One record for each ended alarm an assistant created, the latest way it ended.
  private val endings = outcomeStore?.read().orEmpty().associateByTo(mutableMapOf()) { it.alarmId }
  private val sharedOutcomes = MutableStateFlow<List<AlarmOutcome>>(emptyList())

  /**
   * How assistants' alarms ended, each kept until seven days after the alarm was due, for the
   * creating assistant alone (#29). A deletion the person can still undo is left out, so Undo leaves
   * no false deletion behind. Alarms the person created never appear.
   */
  val outcomes: StateFlow<List<AlarmOutcome>> = sharedOutcomes.asStateFlow()

  /** Forgets the outcomes of alarms a disconnected assistant created, here and in storage. */
  @Synchronized
  fun forgetOutcomesOf(grant: String) {
    if (endings.values.removeAll { it.createdBy == grant }) keepOutcomes()
  }

  /**
   * Records how an assistant's alarm ended. The person's own alarms are not recorded. A deletion
   * passes its alarm as [undoable] so it is not shared while the person can still undo it.
   */
  private fun recordOutcome(alarm: Alarm, kind: AlarmOutcome.Kind, at: Instant, undoable: String? = null) {
    if (alarm.createdBy == USER) return
    endings[alarm.id] =
      AlarmOutcome(alarm.id, alarm.createdBy, alarm.nextRing, kind, at, alarm.externalSource, alarm.externalId)
    keepOutcomes(undoable = undoable)
  }

  /** Drops records seven days after their alarm was due, saves the rest if needed and shares them. */
  private fun keepOutcomes(changed: Boolean = true, undoable: String? = null) {
    val expired = endings.values.filter { !it.scheduledAt.plus(KEEP_OUTCOME).isAfter(now()) }
    expired.forEach { endings.remove(it.alarmId) }
    if (changed || expired.isNotEmpty()) outcomeStore?.write(endings.values)
    shareOutcomes(undoable)
  }

  private fun shareOutcomes(undoable: String? = null) {
    val hidden = setOfNotNull(deletedAlarm.value?.id, undoable)
    sharedOutcomes.value =
      endings.values.filter { it.alarmId !in hidden && it.scheduledAt.plus(KEEP_OUTCOME).isAfter(now()) }
  }

  private val deletedAlarm = MutableStateFlow<Alarm?>(null)

  /** The alarm the person deleted last, until they undo that or the offer to undo it ends. */
  val deleted: StateFlow<Alarm?> = deletedAlarm.asStateFlow()

  private val receipts = receiptStore.read().associateByTo(mutableMapOf()) { it.alarmId }

  private val cancellations =
    (cancellationStore?.read() ?: emptyList()).associateByTo(mutableMapOf()) { it.requestId }
  private val updates =
    updateStore?.read().orEmpty().associateByTo(mutableMapOf()) { it.requestId }

  init {
    val contents = store.read()
    state.value = contents.saved.sortedWith(LIST_ORDER)
    contents.saved.mapTo(restore) { it.id }
    contents.registering.associateByTo(registering) { it.id }
    rescheduling += contents.rescheduling
    // The app can stop after answering an update but before saving the changed alarm. Forget that
    // answer, so the Worker's next delivery of the request is decided again before its deadline.
    val lost = updates.values.filter { answer ->
      answer.status == UpdateAnswer.Status.Applied &&
        state.value.any { it.id == answer.alarmId && it.revision < checkNotNull(answer.revision) }
    }
    if (lost.isNotEmpty()) {
      lost.forEach { updates.remove(it.requestId) }
      updateStore?.write(updates.values)
    }
    // Delivery can send saved answers without fetching the command again. Finish committed
    // removals before restoring rings, processing skips or letting a receiver see the list.
    for (answer in cancellations.values) {
      if (answer.status == Cancellation.Status.Removed) {
        find(answer.alarmId)?.let { remove(it, answer.appliedAt) }
      }
    }
    rescheduleInterrupted()
    skipPassed()
    dropExpiredRecent()
    // The app can stop after saving an alarm but before saving its receipt.
    val missing = state.value.filter { it.id !in receipts }.mapNotNull(::receiptFor)
    if (missing.isNotEmpty()) keep(missing)
    // Replacing the same PendingIntent is safe on either side of a process death.
    // Once due, only an actual broadcast can prove that Android registered it.
    for (alarm in contents.registering) {
      if (!alarm.scheduledAt.isAfter(now())) continue
      try {
        if (alarm.requestId != null) answer(alarm, alarm.answerBy ?: alarm.scheduledAt)
        else schedule(alarm)
      } catch (failure: Exception) {
        // One interrupted registration must not prevent opening the list or ringing another alarm.
        logRegistrationFailure(failure)
      }
    }
  }

  /** Replacing the same Android alarm is safe whether or not Android took it before the stop. */
  private fun rescheduleInterrupted() {
    if (rescheduling.isEmpty()) return
    val failed = mutableSetOf<String>()
    for (alarm in state.value) {
      if (alarm.id in rescheduling && alarm.enabled && alarm.nextRing.isAfter(now())) {
        // A failure keeps the mark, so the next start tries again, and leaves the alarm for the next
        // exact alarm access refresh too (#131).
        if (!reschedule(alarm)) failed += alarm.id
      }
    }
    rescheduling.retainAll(failed)
    update(state.value)
  }

  private fun logRegistrationFailure(failure: Exception) {
    // Android exception messages may contain the alarm's private details.
    Log.e("AgentAlarm", "Alarm registration failed (${failure.javaClass.simpleName})")
  }

  /**
   * Checks whether Android allows exact alarms and returns the alarms this check moved to Recent as
   * Missed, so the person can be told once. The grant broadcast and activity resume can arrive
   * together, in either order.
   *
   * Without access no alarm can ring, so every enabled alarm that is due moves to Recent as Missed
   * instead of ringing late, and each remaining one gets a silent check at its time, which Android
   * delivers without access. With access, an alarm Android lost while access was off moves to
   * Recent once it is clearly overdue, while a ring that is merely in flight is left to Android.
   * Alarms in [ringing] are never missed here: one still ringing after the app restarts may keep
   * ringing while access remains.
   */
  @Synchronized
  fun refreshExactAlarmAccess(ringing: Set<String> = emptySet()): List<Alarm> {
    val allowed = try {
      scheduler.canScheduleExactAlarms()
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      return emptyList()
    }
    if (!allowed) return withoutAccess(ringing)
    exactAlarms.value = true
    val missed = missDue(ringing, now().minus(IN_FLIGHT)) { it.id in restore }
    for (alarm in state.value) {
      if (!alarm.enabled || alarm.id !in restore || !alarm.nextRing.isAfter(now())) continue
      try {
        // Replace the same Android alarm without changing its original receipt or application time.
        scheduler.schedule(alarm)
        restore.remove(alarm.id)
      } catch (_: SecurityException) {
        return missed + withoutAccess(ringing)
      } catch (failure: Exception) {
        // Keep this alarm for a later refresh and let the rest ring.
        logRegistrationFailure(failure)
      }
    }
    // An alarm Android may have lost, but too recent to tell from a ring in flight, gets one more
    // silent check just after that, so it is reported even if the app is not opened (#130).
    for (alarm in state.value) {
      if (!alarm.enabled || alarm.id !in restore || alarm.id in ringing) continue
      if (alarm.nextRing.isAfter(now()) || !alarm.nextRing.isAfter(now().minus(IN_FLIGHT))) continue
      try {
        scheduler.scheduleFollowUpCheck(alarm, alarm.nextRing.plus(IN_FLIGHT).plus(FOLLOW_UP_MARGIN))
      } catch (failure: Exception) {
        logRegistrationFailure(failure)
      }
    }
    return missed
  }

  /** Whether Android allows exact alarms right now. If that cannot be read, assume it does. */
  fun hasExactAlarmAccess(): Boolean =
    try {
      scheduler.canScheduleExactAlarms()
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      true
    }

  private fun missDue(ringing: Set<String>, dueBy: Instant, lost: (Alarm) -> Boolean): List<Alarm> {
    val missed =
      state.value.filter {
        it.enabled && it.id !in ringing && !it.nextRing.isAfter(dueBy) && lost(it)
      }
    if (missed.isNotEmpty()) finish(missed.map { it.id }.toSet(), Outcome.Missed)
    return missed
  }

  private fun accessWithdrawn() {
    exactAlarms.value = false
    state.value.mapTo(restore) { it.id }
  }

  /** Reports what came due without access and asks Android for a check at each remaining time. */
  private fun withoutAccess(ringing: Set<String>): List<Alarm> {
    accessWithdrawn()
    skipPassed()
    val missed = missDue(ringing, now()) { true }
    for (alarm in state.value) {
      if (!alarm.enabled) continue
      try {
        scheduler.scheduleDueCheck(alarm)
      } catch (failure: Exception) {
        logRegistrationFailure(failure)
      }
    }
    return missed
  }

  /**
   * Android forgets every alarm when the phone restarts. Gives it back each enabled alarm's next
   * ring, including a snooze, and each disabled alarm's silent skip. Enabled alarms that came due
   * while the phone was off move to Recent as Missed and are returned so the person can be told,
   * because ringing them late would be wrong. Disabled ones move to Recent as Skipped. Call only
   * after a restart: in a running phone an alarm that is due may still be ringing.
   */
  @Synchronized
  fun recoverAfterReboot(): List<Alarm> {
    skipPassed()
    val missed = state.value.filter { it.enabled && !it.nextRing.isAfter(now()) }
    if (missed.isNotEmpty()) finish(missed.map { it.id }.toSet(), Outcome.Missed)
    state.value.mapTo(restore) { it.id }
    val missedSince = refreshExactAlarmAccess()
    state.value.filter { !it.enabled }.forEach(::expectSkip)
    return missed + missedSince
  }

  fun save(scheduledAt: Instant, label: String? = null): SaveResult =
    schedule(
      Alarm(
        id = UUID.randomUUID().toString(),
        scheduledAt = scheduledAt,
        label = label,
        lastModifiedAt = now(),
      )
    )

  /**
   * Applies an assistant's request once. A repeat gets the first receipt, even after the alarm is
   * gone. A request whose external reference matches a current alarm, whoever made it and even if
   * it is off, leaves that alarm unchanged and gets it back. Any request read at or after its
   * deadline is answered too late and changes nothing (#58), except an interrupted registration,
   * which Android may still ring. The deadline is the request's time, or earlier if a change folded
   * into it moved it later (#17). Returns null when Android could not register the alarm for now,
   * or for that interrupted registration after its deadline.
   */
  @Synchronized
  internal fun answer(request: Alarm, deadline: Instant = request.scheduledAt): Receipt? {
    val requestId = checkNotNull(request.requestId)
    receipts[request.id]?.let {
      check(it.requestId == requestId)
      return it
    }
    // A cancellation that overtook this creation stops it for good.
    if (cancellations.values.any { it.alarmId == request.id && it.status != Cancellation.Status.NotDelivered }) {
      return null
    }
    // An interrupted registration of this request was already the commitment's alarm.
    val existing = if (request.id in registering) null else committed(request)
    if (existing != null) {
      val answeredAt = now()
      // Never schedule late. Say so, because the assistant can do nothing more with this request.
      val receipt =
        if (deadline.isAfter(answeredAt)) {
          Receipt(requestId, request.id, answeredAt, false, existing.id, existing.revision)
        } else {
          Receipt(requestId, request.id, appliedAt = null, tooLate = true)
        }
      return receipt.also { keep(listOf(it)) }
    }
    // Android may already hold an interrupted registration, so only its broadcast can settle it.
    val interrupted = request.id in registering
    // A change folded into the request may have moved it after its deadline (#17), which still ends
    // it, so it is late exactly as a request read after its time.
    if (!deadline.isAfter(now())) {
      return if (interrupted) null
      else Receipt(requestId, request.id, appliedAt = null, tooLate = true).also { keep(listOf(it)) }
    }
    // The phone has the last word on the limit, because only it knows every current alarm (#128).
    if (!interrupted && assistantAlarms(except = request.id) >= MAX_ASSISTANT_ALARMS) {
      return Receipt(requestId, request.id, appliedAt = null, refusal = Receipt.Refusal.AssistantLimit)
        .also { keep(listOf(it)) }
    }
    // Saved with the registration, so a restart keeps the deadline (#127).
    val registration =
      if (deadline.isBefore(request.scheduledAt)) request.copy(answerBy = deadline) else request
    val receipt =
      when (val result = schedule(registration)) {
        is SaveResult.Saved -> Receipt(requestId, request.id, result.alarm.appliedAt)
        SaveResult.ExactAlarmAccessRequired -> Receipt(requestId, request.id, appliedAt = null)
        SaveResult.TooManyAlarms ->
          Receipt(requestId, request.id, appliedAt = null, refusal = Receipt.Refusal.PhoneFull)
        // Never schedule late, and say so, because the assistant would otherwise be told the alarm
        // may still ring.
        SaveResult.NotInFuture ->
          if (interrupted) return null
          else Receipt(requestId, request.id, appliedAt = null, tooLate = true)
        SaveResult.SchedulingUnavailable -> return null
      }
    keep(listOf(receipt))
    return receipt
  }

  /**
   * Applies an assistant's change once, only to the revision it read and only before its deadline,
   * which a later snooze never extends. A repeat gets the first answer, even after later changes.
   * Returns null, keeping nothing, at or after the deadline, while the alarm may be ringing, or when
   * Android could not register a new time for a reason other than exact alarm access. A new time
   * ends a snooze and makes the assistant the author of the time. The person's on or off choice
   * stays. A refused new time changes nothing, so the alarm still rings as it was set.
   */
  @Synchronized
  internal fun update(request: UpdateRequest): UpdateAnswer? {
    updates[request.requestId]?.let {
      check(it.alarmId == request.alarmId)
      return it
    }
    val answeredAt = now()
    if (!request.deadline.isAfter(answeredAt)) return null
    val existing = find(request.alarmId)
    fun answer(status: UpdateAnswer.Status, revision: Int?) =
      UpdateAnswer(request.requestId, request.alarmId, request.sequence, status, revision, answeredAt)
    if (existing == null) return answer(UpdateAnswer.Status.NotFound, null).also(::keep)
    // A due alarm is ringing or about to. Its deadline has passed in all but a race.
    if (!existing.nextRing.isAfter(answeredAt)) return null
    if (existing.revision != request.expectedRevision) {
      return answer(UpdateAnswer.Status.Conflict, existing.revision).also(::keep)
    }
    val changes = request.changes
    val moved =
      if (changes.scheduledAt == null || changes.scheduledAt == existing.nextRing) existing
      else
        existing.copy(
          scheduledAt = changes.scheduledAt,
          snoozedUntil = null,
          lastTimeChangedBy = request.grantId,
        )
    val edited =
      moved.copy(
        label = changes.label.or(moved.label),
        referenceTime = changes.referenceTime.or(moved.referenceTime),
        offsetMinutes = changes.offsetMinutes.or(moved.offsetMinutes),
        metadata = changes.metadata.or(moved.metadata),
        revision = existing.revision + 1,
        lastModifiedBy = request.grantId,
        lastModifiedAt = answeredAt,
      )
    val newRing = edited.nextRing != existing.nextRing
    if (newRing && !edited.nextRing.isAfter(now())) return null
    val applied = answer(UpdateAnswer.Status.Applied, edited.revision)
    if (newRing && edited.enabled) {
      when (replaceRing(edited, minOf(request.deadline, existing.nextRing, edited.nextRing), applied)) {
        SaveResult.ExactAlarmAccessRequired ->
          return answer(UpdateAnswer.Status.AccessRequired, null).also(::keep)
        SaveResult.TooManyAlarms -> return answer(UpdateAnswer.Status.PhoneFull, null).also(::keep)
        null -> Unit
        else -> return null
      }
    } else {
      keep(applied)
      replace(edited)
      if (newRing) expectSkip(edited)
    }
    return applied
  }

  /** Current alarms an assistant created, including those Android is taking now. */
  private fun assistantAlarms(except: String): Int =
    (state.value + registering.values)
      .filter { it.createdBy != USER && it.id != except }
      .distinctBy { it.id }
      .size

  /** Answers to updates that the Worker may not have, including those for alarms that are gone. */
  @Synchronized
  internal fun undeliveredUpdates(): List<UpdateAnswer> = updates.values.filterNot { it.delivered }

  @Synchronized
  internal fun markDelivered(answer: UpdateAnswer) {
    if (updates[answer.requestId]?.delivered == false) keep(answer.copy(delivered = true))
  }

  /** The new value, which may be null to remove the field, or [current] if this is not a change. */
  private fun <T> Change<T>?.or(current: T?): T? = if (this == null) current else value

  private fun keep(answer: UpdateAnswer) {
    updates[answer.requestId] = answer
    updateStore?.write(updates.values)
  }

  /** The current alarm with the same external source and ID as [request], if it has them. */
  private fun committed(request: Alarm): Alarm? = state.value.firstOrNull { it.sameReferenceAs(request) }

  /** Receipts the Worker may not have, including those for alarms that are gone. */
  @Synchronized
  internal fun undelivered(): List<Receipt> = receipts.values.filterNot { it.delivered }

  @Synchronized
  internal fun markDelivered(receipt: Receipt) {
    if (receipts[receipt.alarmId]?.delivered == false) keep(listOf(receipt.copy(delivered = true)))
  }

  /**
   * Removes an assistant's alarm once, if it is unchanged since the assistant read it. A repeat
   * gets the first answer. Returns null at or after the deadline, which a later snooze cannot
   * extend, or while the alarm is due to ring.
   */
  @Synchronized
  internal fun cancel(request: CancelRequest): Cancellation? {
    cancellations[request.requestId]?.let { answered ->
      // The app can stop after saving the answer but before removing the alarm.
      if (answered.status == Cancellation.Status.Removed)
        find(answered.alarmId)?.let { remove(it, answered.appliedAt) }
      return answered
    }
    val appliedAt = now()
    if (!appliedAt.isBefore(request.deadline)) return null
    val alarm = find(request.alarmId)
    if (alarm != null && !alarm.nextRing.isAfter(appliedAt)) return null
    val answer =
      Cancellation(
        requestId = request.requestId,
        alarmId = request.alarmId,
        sequence = request.sequence,
        status =
          when {
            alarm == null && request.alarmId !in receipts -> Cancellation.Status.Prevented
            alarm == null -> Cancellation.Status.Absent
            alarm.revision != request.expectedRevision -> Cancellation.Status.Conflict
            else -> Cancellation.Status.Removed
          },
        revision =
          when {
            alarm == null -> null
            alarm.revision != request.expectedRevision -> alarm.revision
            else -> alarm.revision + 1
          },
        appliedAt = appliedAt,
      )
    // Record the answer first, so a creation that arrives later finds it even after a crash.
    keepCancellation(answer)
    when {
      answer.status == Cancellation.Status.Removed -> remove(checkNotNull(alarm), answer.appliedAt)
      alarm == null -> registering[request.alarmId]?.let(::abandon)
    }
    return answer
  }

  /**
   * Answers the Worker's question, asked after the deadline of a creation it never heard about
   * (#19): the receipt the phone kept, or, if it never had the request, an answer saying so, which
   * also refuses any late copy of it for good. Returns null while an interrupted registration means
   * Android may still ring the alarm.
   */
  @Synchronized
  internal fun reconcileCreation(requestId: String, alarmId: String): Reconciled<Receipt>? {
    receipts[alarmId]?.let { return if (it.requestId == requestId) Reconciled(it, false) else null }
    find(alarmId)?.let { alarm ->
      return if (alarm.requestId == requestId) receiptFor(alarm)?.let { Reconciled(it, false) } else null
    }
    if (alarmId in registering) return null
    val answer = Receipt(requestId, alarmId, appliedAt = null, notDelivered = true)
    keep(listOf(answer))
    return Reconciled(answer, firstTime = true)
  }

  /** As [reconcileCreation], for an update. The phone saves its answer before changing the alarm. */
  @Synchronized
  internal fun reconcileUpdate(requestId: String, alarmId: String, sequence: Int): Reconciled<UpdateAnswer> {
    updates[requestId]?.let { return Reconciled(it, false) }
    val answer = UpdateAnswer(requestId, alarmId, sequence, UpdateAnswer.Status.NotDelivered, null, now())
    keep(answer)
    return Reconciled(answer, firstTime = true)
  }

  /** As [reconcileCreation], for a cancellation. The phone saves its answer before removing the alarm. */
  @Synchronized
  internal fun reconcileCancellation(requestId: String, alarmId: String, sequence: Int): Reconciled<Cancellation> {
    cancellations[requestId]?.let { return Reconciled(it, false) }
    val answer = Cancellation(requestId, alarmId, sequence, Cancellation.Status.NotDelivered, null, now())
    keepCancellation(answer)
    return Reconciled(answer, firstTime = true)
  }

  /** Answers to cancellations that the Worker may not have. */
  @Synchronized
  internal fun undeliveredCancellations(): List<Cancellation> =
    cancellations.values.filterNot { it.delivered }

  @Synchronized
  internal fun markDelivered(cancellation: Cancellation) {
    if (cancellations[cancellation.requestId]?.delivered == false)
      keepCancellation(cancellation.copy(delivered = true))
  }

  private fun keepCancellation(cancellation: Cancellation) {
    cancellations[cancellation.requestId] = cancellation
    cancellationStore?.write(cancellations.values)
  }

  /** Takes an assistant's cancelled alarm off the list. It does not go to Recent. */
  private fun remove(alarm: Alarm, cancelledAt: Instant) {
    // Recorded first, so a failure cannot lose the alarm from both the list and its outcome.
    recordOutcome(alarm, AlarmOutcome.Kind.Cancelled, cancelledAt)
    update(state.value - alarm)
    restore.remove(alarm.id)
    unregister(alarm.id)
  }

  /** Stops a creation whose registration was interrupted. It was never confirmed. */
  private fun abandon(alarm: Alarm) {
    discardRegistration(alarm)
    unregister(alarm.id)
  }

  private fun unregister(id: String) {
    // Once the alarm is gone, receive ignores a ring that is already on its way.
    try {
      scheduler.cancel(id)
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
    }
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
    if (!scheduledAt.isAfter(now())) return SaveResult.NotInFuture
    val allowed = try {
      scheduler.canScheduleExactAlarms()
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      return SaveResult.SchedulingUnavailable
    }
    if (!allowed) return refused(alarm)
    val appliedAt = now()
    val saved =
      if (alarm.requestId == null) alarm
      else alarm.copy(appliedAt = appliedAt, lastModifiedAt = appliedAt)
    // Persist the identity before Android can fire. Do not list it or infer a
    // successful receipt from an interrupted registration.
    val recovering = saved.id in registering
    if (!recovering) {
      store.write(state.value, registering.values + saved, rescheduling)
      registering[saved.id] = saved
    }
    if (!scheduledAt.isAfter(now())) {
      if (!recovering) discardRegistration(saved)
      return SaveResult.NotInFuture
    }
    try {
      scheduler.schedule(saved)
    } catch (_: SecurityException) {
      return refused(saved)
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      // A previous attempt may already have registered the alarm. Keep its
      // record for another restart or broadcast. A new request can be redelivered.
      if (!recovering) discardRegistration(saved)
      return if (failure.isAlarmLimit()) SaveResult.TooManyAlarms else SaveResult.SchedulingUnavailable
    }
    registered(saved)
    return SaveResult.Saved(saved)
  }

  private fun refused(alarm: Alarm): SaveResult {
    accessWithdrawn()
    discardRegistration(alarm)
    return SaveResult.ExactAlarmAccessRequired
  }

  private fun discardRegistration(alarm: Alarm) {
    if (registering.remove(alarm.id) != null) store.write(state.value, registering.values, rescheduling)
  }

  private fun registered(alarm: Alarm) {
    update(state.value + alarm.copy(answerBy = null), registering.values.filterNot { it.id == alarm.id })
    registering.remove(alarm.id)
  }

  /**
   * Returns the alarm that Android delivered if it should ring. A receiver on the main thread must
   * wait for a background registration to finish.
   */
  @Synchronized
  internal fun receive(id: String): Alarm? {
    find(id)?.let { alarm ->
      if (alarm.enabled) return alarm
      skipPassed()
      return null
    }
    val interrupted = registering[id]?.copy(answerBy = null) ?: return null
    registered(interrupted)
    receiptFor(interrupted)?.let { keep(listOf(it)) }
    return interrupted
  }

  /**
   * Changes when an alarm next rings and its label, and records the person as the author. A new time
   * ends a snooze. The same [ringsAt] as before leaves the scheduled time, any snooze and the author
   * of the time alone. Everything else stays, including the request that created it and that
   * request's receipt, so a repeat cannot undo the edit. A disabled alarm stays off. An edit that
   * Android refuses changes nothing, and the alarm still rings as it was set.
   */
  @Synchronized
  fun edit(id: String, ringsAt: Instant, label: String?): SaveResult {
    // The alarm may have rung and been dismissed while the person was editing it.
    val existing = find(id) ?: return save(ringsAt, label)
    if (!ringsAt.isAfter(now())) return SaveResult.NotInFuture
    val moved =
      if (ringsAt == existing.nextRing) existing
      else existing.copy(scheduledAt = ringsAt, snoozedUntil = null, lastTimeChangedBy = USER)
    val edited = moved.copy(label = label).changedByPerson()
    if (edited.enabled) {
      replaceRing(edited, ringsAt)?.let { return it }
    } else {
      replace(edited)
      expectSkip(edited)
    }
    return SaveResult.Saved(edited)
  }

  /**
   * Turns an alarm on or off for the person before its next ring. Its time, snooze and other details
   * stay. Returns null if the alarm is gone.
   */
  @Synchronized
  fun setEnabled(id: String, enabled: Boolean): SaveResult? {
    val existing = find(id) ?: return null
    if (!existing.nextRing.isAfter(now())) {
      skipPassed()
      return SaveResult.NotInFuture
    }
    if (existing.enabled == enabled) return SaveResult.Saved(existing)
    val changed = existing.copy(enabled = enabled).changedByPerson()
    if (enabled) register(changed)?.let { return it }
    replace(changed)
    // Once the list says off, receive ignores a ring that is already on its way.
    if (!enabled) expectSkip(changed)
    return SaveResult.Saved(changed)
  }

  /** Without this broadcast, the alarm moves to Recent when the app next opens. */
  private fun expectSkip(alarm: Alarm) {
    try {
      scheduler.scheduleSkip(alarm)
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
    }
  }

  /**
   * Save the new revision with the same recovery marker as a snooze before Android can take
   * the ring. Keep the old list in memory until Android accepts, so refusal can restore it
   * without ever publishing a change. A saved answer alone fails the revision check on open.
   */
  private fun replaceRing(edited: Alarm, deadline: Instant, answer: UpdateAnswer? = null): SaveResult? {
    checkAccess()?.let { return it }
    if (answer != null) updateStore?.write(updates.values + answer)
    if (!deadline.isAfter(now())) {
      if (answer != null) updateStore?.write(updates.values)
      return SaveResult.NotInFuture
    }
    val changed = state.value.map { if (it.id == edited.id) edited else it }
    store.write(changed, registering.values, rescheduling + edited.id)
    val failure = if (deadline.isAfter(now())) giveRingToAndroid(edited) else SaveResult.NotInFuture
    if (failure != null) {
      store.write(state.value, registering.values, rescheduling)
      if (answer != null) updateStore?.write(updates.values)
      return failure
    }
    update(changed)
    if (answer != null) updates[answer.requestId] = answer
    return null
  }

  private fun checkAccess(): SaveResult? {
    try {
      if (scheduler.canScheduleExactAlarms()) return null
    } catch (_: SecurityException) {
      accessWithdrawn()
      return SaveResult.ExactAlarmAccessRequired
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      return SaveResult.SchedulingUnavailable
    }
    accessWithdrawn()
    return SaveResult.ExactAlarmAccessRequired
  }

  /** Gives Android the next ring of a listed alarm, or returns why that failed. */
  private fun register(alarm: Alarm): SaveResult? = checkAccess() ?: giveRingToAndroid(alarm)

  private fun giveRingToAndroid(alarm: Alarm): SaveResult? {
    try {
      scheduler.schedule(alarm)
    } catch (_: SecurityException) {
      accessWithdrawn()
      return SaveResult.ExactAlarmAccessRequired
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      return if (failure.isAlarmLimit()) SaveResult.TooManyAlarms else SaveResult.SchedulingUnavailable
    }
    restore.remove(alarm.id)
    return null
  }

  /** Removes an alarm for the person and offers it in [deleted]. Its receipt stays. */
  @Synchronized
  fun delete(id: String) {
    val existing = find(id) ?: return
    // Shared only once the offer to undo it ends.
    recordOutcome(existing, AlarmOutcome.Kind.Deleted, now(), undoable = id)
    update(state.value - existing)
    restore.remove(id)
    // Once the alarm is gone, receive ignores a ring that is already on its way.
    try {
      scheduler.cancel(id)
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
    }
    deletedAlarm.value = existing.changedByPerson()
    shareOutcomes()
  }

  /**
   * Puts the [deleted] alarm back as it was, or returns null if there is none. If a newer alarm took
   * its external reference meanwhile, it returns without that reference. Once its time has
   * passed it stays deleted, or goes to Recent as Skipped if it was off. Without exact alarm access it
   * returns like every other blocked alarm, to be scheduled when access does. If Android refuses it
   * for another reason it returns turned off, because it would not ring.
   */
  @Synchronized
  fun undoDelete(): SaveResult? {
    val restored = (deletedAlarm.value ?: return null).changedByPerson().withoutTakenReference()
    deletedAlarm.value = null
    if (!restored.enabled) {
      forgetOutcome(restored.id)
      update(state.value + restored)
      if (restored.nextRing.isAfter(now())) {
        expectSkip(restored)
        return SaveResult.Saved(restored)
      }
      skipPassed()
      return SaveResult.NotInFuture
    }
    if (!restored.nextRing.isAfter(now())) {
      // It stays deleted, so its deletion is shared now.
      shareOutcomes()
      return SaveResult.NotInFuture
    }
    forgetOutcome(restored.id)
    val problem = register(restored)
    val off = problem == SaveResult.SchedulingUnavailable || problem == SaveResult.TooManyAlarms
    update(state.value + restored.copy(enabled = !off))
    if (problem == SaveResult.ExactAlarmAccessRequired) restore += restored.id
    return problem ?: SaveResult.Saved(restored)
  }

  /** Ends the offer to undo deleting this alarm. A later deletion keeps its own offer. */
  @Synchronized
  fun forgetDeleted(alarm: Alarm) {
    if (deletedAlarm.value == alarm) deletedAlarm.value = null
    shareOutcomes()
  }

  /** An undone deletion leaves no record that the alarm ended. */
  private fun forgetOutcome(id: String) {
    if (endings.remove(id) != null) keepOutcomes()
  }

  /**
   * A newer alarm may have taken this alarm's external reference while it was deleted. Only one
   * current alarm may have a reference, so this one returns without it and keeps everything else.
   */
  private fun Alarm.withoutTakenReference(): Alarm =
    if (state.value.none { it.sameReferenceAs(this) }) this
    else copy(externalSource = null, externalId = null)

  private fun Alarm.sameReferenceAs(other: Alarm) =
    externalSource != null && externalSource == other.externalSource && externalId == other.externalId

  private fun Alarm.changedByPerson() =
    copy(revision = revision + 1, lastModifiedBy = USER, lastModifiedAt = now())

  private fun replace(alarm: Alarm) = update(state.value.map { if (it.id == alarm.id) alarm else it })

  fun find(id: String): Alarm? = state.value.firstOrNull { it.id == id }

  /**
   * Postpones ringing alarms together by ten minutes and returns the IDs it postponed. An alarm
   * that Android would not ring again on time stays unchanged and must keep ringing.
   */
  @Synchronized
  fun snooze(ids: Set<String>): Set<String> {
    val until = now().plus(SNOOZE).truncatedTo(ChronoUnit.MILLIS)
    val wanted = state.value.filter { it.id in ids }.map { it.copy(snoozedUntil = until) }
    val allowed = try {
      scheduler.canScheduleExactAlarms()
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      false
    }
    if (wanted.isEmpty() || !allowed) return emptySet()
    // Save the snooze before Android can hold it, as for a new alarm. Android can stop the app the
    // moment it takes the ring, and the app must still know when the alarm rings next.
    val ringing = state.value
    val pending = wanted.associateBy { it.id }
    rescheduling += pending.keys
    update(ringing.map { pending[it.id] ?: it })
    val snoozed = wanted.filter(::reschedule).associateBy { it.id }
    rescheduling -= pending.keys
    update(ringing.map { snoozed[it.id] ?: it })
    return snoozed.keys
  }

  /** Moves a saved alarm to its next ring. One failure must not stop the others. */
  private fun reschedule(alarm: Alarm): Boolean =
    try {
      scheduler.canScheduleExactAlarms().also {
        if (it) {
          scheduler.schedule(alarm)
          restore.remove(alarm.id)
        }
      }
    } catch (failure: Exception) {
      logRegistrationFailure(failure)
      false
    }

  /** Moves alarms the person silenced while they were ringing to Recent. */
  fun dismiss(ids: Set<String>) = finish(ids, Outcome.Completed)

  /** Moves alarms that rang unattended to Recent. */
  fun miss(ids: Set<String>) = finish(ids, Outcome.Missed)

  /** Moves alarms that were still off at their time to Recent without a sound or notification. */
  @Synchronized
  fun skipPassed() {
    val passed = state.value.filter { !it.enabled && !it.nextRing.isAfter(now()) }
    if (passed.isNotEmpty()) finish(passed.map { it.id }.toSet(), Outcome.Skipped)
  }

  /**
   * Forgets Recent alarms that ended seven or more days ago, and outcomes of assistants' alarms that
   * were due seven or more days ago, here and in storage.
   */
  @Synchronized
  fun dropExpiredRecent() {
    keepOutcomes(changed = false)
    val kept = recentState.value.filter { it.endedAt.isAfter(now().minus(KEEP_RECENT)) }
    if (kept.size == recentState.value.size) return
    recentStore.write(kept)
    recentState.value = kept
  }

  @Synchronized
  private fun finish(ids: Set<String>, outcome: Outcome) {
    val endedAt = now()
    val (finished, remaining) = state.value.partition { it.id in ids }
    val added = finished.map {
      // The app may only notice a skipped alarm the next time it opens.
      val ended = if (outcome == Outcome.Skipped) it.nextRing else endedAt
      recordOutcome(
        it,
        when (outcome) {
          Outcome.Completed -> AlarmOutcome.Kind.Dismissed
          Outcome.Missed -> AlarmOutcome.Kind.Missed
          Outcome.Skipped -> AlarmOutcome.Kind.Skipped
        },
        ended,
      )
      RecentAlarm(it.id, it.scheduledAt, it.label, outcome, ended)
    }
    val recent =
      (added + recentState.value.filter { it.id !in ids })
        .filter { it.endedAt.isAfter(endedAt.minus(KEEP_RECENT)) }
        .sortedByDescending { it.endedAt }
    // Record the outcome first so that a failure can never lose the alarm from both lists.
    recentStore.write(recent)
    recentState.value = recent
    update(remaining)
  }

  private fun update(alarms: List<Alarm>, pending: Collection<Alarm> = registering.values) {
    val sorted = alarms.sortedWith(LIST_ORDER)
    store.write(sorted, pending, rescheduling)
    state.value = sorted
  }

  private companion object {
    const val USER = "user"

    /** Current alarms that assistants created, all of them together (#128). Manual ones don't count. */
    const val MAX_ASSISTANT_ALARMS = 100
    val LIST_ORDER = compareBy<Alarm>({ !it.enabled }, { it.nextRing })
    val SNOOZE: Duration = Duration.ofMinutes(10)
    val KEEP_RECENT: Duration = Duration.ofDays(7)

    /** How long after an assistant's alarm was due its creator may still learn how it ended. */
    val KEEP_OUTCOME: Duration = Duration.ofDays(7)

    /** How long Android may take to deliver a ring that is due. Overdue beyond this, it was lost. */
    val IN_FLIGHT: Duration = Duration.ofMinutes(1)

    /** How long after [IN_FLIGHT] a follow-up check comes, so it is clearly past it. */
    private val FOLLOW_UP_MARGIN: Duration = Duration.ofSeconds(5)
  }
}

sealed interface SaveResult {
  data class Saved(val alarm: Alarm) : SaveResult

  data object NotInFuture : SaveResult

  data object SchedulingUnavailable : SaveResult

  data object ExactAlarmAccessRequired : SaveResult

  /**
   * Android already holds as many alarms as it lets one app register (#145), so it took nothing.
   * Alarms already set stay as they were. Deleting alarms makes room.
   */
  data object TooManyAlarms : SaveResult
}

/** Android's own refusal once an app holds its limit of registered alarms (500 since Android 10). */
private fun Exception.isAlarmLimit() =
  this is IllegalStateException &&
    message.orEmpty().let { "limit of concurrent alarms" in it || "Too many alarms" in it }
