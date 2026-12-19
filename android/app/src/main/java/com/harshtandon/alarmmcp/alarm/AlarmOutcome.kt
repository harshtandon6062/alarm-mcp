package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/**
 * How an alarm an assistant created ended. Only that assistant may learn it, and only until seven
 * days after the alarm was due to ring (#29). Recent stays on the phone; this is a separate,
 * smaller record without the label or custom metadata.
 */
data class AlarmOutcome(
  val alarmId: String,
  /** The grant of the assistant that created the alarm. */
  val createdBy: String,
  /** Final due time, including any snoozes. The record expires seven days later. */
  val scheduledAt: Instant,
  val kind: Kind,
  /** When the alarm ended. */
  val at: Instant,
  val externalSource: String? = null,
  val externalId: String? = null,
) {
  enum class Kind(val shared: String) {
    /** The person deleted it and can no longer undo that. */
    Deleted("deleted"),
    /** The person dismissed it while it rang. */
    Dismissed("dismissed"),
    /** It timed out unattended or came due while it could not ring. */
    Missed("missed"),
    /** It was off when its time came. */
    Skipped("skipped"),
    /** An assistant cancelled it. */
    Cancelled("cancelled"),
  }
}
