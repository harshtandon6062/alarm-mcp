package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** A one-time alert the phone rings at a fixed instant. */
data class Alarm(val id: String, val scheduledAt: Instant)
