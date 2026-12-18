package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** The phone's lasting answer to an assistant's request. It outlives the alarm it created. */
internal data class Receipt(
  val requestId: String,
  val alarmId: String,
  /**
   * When Android scheduled the alarm, or null if exact alarm access was missing or the request came
   * [tooLate].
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
  /**
   * Whether a current alarm already had the request's external reference but the phone read the
   * request after its time. Nothing was changed or scheduled.
   */
  val tooLate: Boolean = false,
)
