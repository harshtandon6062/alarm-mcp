package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** An assistant's request to remove an alarm, as the Worker sends it. */
internal data class CancelRequest(
  val requestId: String,
  val alarmId: String,
  /** Orders the commands for one alarm. The creation is 1. */
  val sequence: Int,
  /** The alarm's revision when the assistant asked. Any change since defeats the cancellation. */
  val expectedRevision: Int,
  /** The alarm's ring when the assistant asked. A later snooze cannot extend it. */
  val deadline: Instant,
)

/**
 * The phone's lasting answer to a cancellation. It outlives the alarm and keeps a creation that
 * arrives after it from ever setting the alarm.
 */
internal data class Cancellation(
  val requestId: String,
  val alarmId: String,
  val sequence: Int,
  val status: Status,
  /** The revision the removal gave the alarm, or its current revision after a conflict. */
  val revision: Int?,
  val appliedAt: Instant,
  /** Whether the Worker has accepted this answer. Until then every contact sends it again. */
  val delivered: Boolean = false,
) {
  enum class Status {
    /** The phone removed the alarm. */
    Removed,
    /** The phone never applied the alarm's creation and will not apply it later. */
    Prevented,
    /** The phone applied the alarm once, and it is gone. A later creation is still refused. */
    Absent,
    /** The alarm changed after the assistant read it, so it stays. */
    Conflict,
    /**
     * The phone never had the request before its deadline, so nothing was removed (#19). Unlike an
     * applied cancellation it does not stop a later creation.
     */
    NotDelivered,
  }
}
