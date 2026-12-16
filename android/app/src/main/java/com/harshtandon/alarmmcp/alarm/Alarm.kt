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
) {
  companion object {
    const val MAX_LABEL_LENGTH = 100
  }
}
