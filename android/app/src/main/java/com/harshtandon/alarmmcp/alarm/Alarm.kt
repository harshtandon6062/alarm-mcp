package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** A one-time alert the phone rings at a fixed instant. */
data class Alarm(
  val id: String,
  val scheduledAt: Instant,
  val label: String? = null,
  val requestId: String? = null,
  val createdBy: String = "user",
  val appliedAt: Instant? = null,
  /** Goes up by one whenever the person or an assistant changes the alarm. A snooze does not count. */
  val revision: Int = 1,
  /** An assistant's grant ID, or "user" for a change made in the app, like the other authors. */
  val lastModifiedBy: String = createdBy,
  val lastModifiedAt: Instant = appliedAt ?: Instant.now(),
  /** Who last chose the time. Changing only the label leaves it alone. */
  val lastTimeChangedBy: String = createdBy,
)
