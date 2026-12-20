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
  /**
   * The commitment an assistant tied this alarm to, such as a calendar and an event in it. Another
   * request with the same source and ID gets this alarm back unchanged while it exists.
   */
  val externalSource: String? = null,
  val externalId: String? = null,
  /** When the commitment itself happens. */
  val referenceTime: Instant? = null,
  /** How many minutes before [referenceTime] the assistant meant the alarm to ring. */
  val offsetMinutes: Int? = null,
  /** An assistant's custom pairs as a JSON object. Data only, never shown as instructions. */
  val metadata: String? = null,
  /**
   * Only while an assistant's alarm is being registered: its request's deadline, when a change
   * folded into the request moved the alarm later (#17). Saved so a restart after the deadline never
   * registers it anew (#127). A listed alarm never has one.
   */
  val answerBy: Instant? = null,
) {
  /** When the phone rings next, which a snooze postpones past the scheduled time. */
  val nextRing: Instant
    get() = snoozedUntil ?: scheduledAt

  companion object {
    const val MAX_LABEL_LENGTH = 100
  }
}
