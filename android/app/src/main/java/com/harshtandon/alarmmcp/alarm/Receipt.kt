package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** The phone's lasting answer to an assistant's request. It outlives the alarm it created. */
internal data class Receipt(
  val requestId: String,
  val alarmId: String,
  /**
   * When Android scheduled the alarm, or null if exact alarm access was missing, the request came
   * [tooLate] or a limit stopped it ([refusal]).
   */
  val appliedAt: Instant?,
  /** Whether the Worker has accepted this receipt. Until then every contact sends it again. */
  val delivered: Boolean = false,
  /**
   * The current alarm that already had the request's external reference, which the request left
   * unchanged. [alarmId] is then the ID the request offered, which no alarm uses.
   */
  val existingAlarmId: String? = null,
  /** That alarm's revision when the phone answered. */
  val existingRevision: Int? = null,
  /** Whether the phone read the request after its time. Nothing was changed or scheduled. */
  val tooLate: Boolean = false,
  /**
   * Whether the phone told the Worker, after the request's deadline, that it never had the request
   * (#19). Nothing was changed or scheduled, and a late copy of the request never will be.
   */
  val notDelivered: Boolean = false,
  /** Why the phone set nothing although the request came in time, when a limit stopped it. */
  val refusal: Refusal? = null,
) {
  enum class Refusal {
    /** Assistants already had [Alarms.MAX_ASSISTANT_ALARMS] current alarms (#128). */
    AssistantLimit,
    /** Android already held as many alarms as it lets the app register (#145). */
    PhoneFull,
  }
}
