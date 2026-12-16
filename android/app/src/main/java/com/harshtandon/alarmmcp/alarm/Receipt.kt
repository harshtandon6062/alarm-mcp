package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** The phone's lasting answer to an assistant's request. It outlives the alarm it created. */
internal data class Receipt(
  val requestId: String,
  val alarmId: String,
  /** When Android scheduled the alarm, or null if exact alarm access was missing. */
  val appliedAt: Instant?,
  /** Whether the Worker has accepted this receipt. Until then every contact sends it again. */
  val delivered: Boolean = false,
)
