package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/**
 * An alarm that is over, with only what is needed to reuse it. It stays on this phone and is never
 * shared with assistants.
 */
data class RecentAlarm(
  val id: String,
  val scheduledAt: Instant,
  val label: String?,
  val outcome: Outcome,
  val endedAt: Instant,
)

enum class Outcome {
  /** The person dismissed it while it rang. */
  Completed,
  /** Nobody answered it. */
  Missed,
  /** It was off when its time came. */
  Skipped,
}
