package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** A one-time alert the phone rings at a fixed instant. */
data class Alarm(
  val id: String,
  val scheduledAt: Instant,
  /** An optional short name of up to [MAX_LABEL_LENGTH] characters. */
  val label: String? = null,
  val requestId: String? = null,
  val createdBy: String = "user",
  val appliedAt: Instant? = null,
  val snoozedUntil: Instant? = null,
  /** Only the person turns an alarm off or on. A disabled alarm does not ring. */
  val enabled: Boolean = true,
  /** Goes up by one whenever the person or an assistant changes the alarm. A snooze does not count. */
  val revision: Int = 1,
  /** An assistant's grant ID, or "user" for a change made in the app, like the other authors. */
  val lastModifiedBy: String = createdBy,
  val lastModifiedAt: Instant = appliedAt ?: Instant.now(),
  /** Who last changed [scheduledAt]. Changing only the label leaves it alone. */
  val lastTimeChangedBy: String = createdBy,
) {
  /** When the phone rings next, which a snooze postpones past the scheduled time. */
  val nextRing: Instant
    get() = snoozedUntil ?: scheduledAt

  companion object {
    const val MAX_LABEL_LENGTH = 100
  }
}
