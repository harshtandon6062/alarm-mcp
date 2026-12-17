package com.harshtandon.alarmmcp.ringing

import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant

/**
 * The alarm a ring request rings, or null. The receiver has just confirmed a first request.
 * Android repeats a request after a restart, when the alarm may have ended or been snoozed.
 */
internal fun alarmToRing(saved: Alarm?, delivered: Alarm, redelivered: Boolean, now: Instant): Alarm? =
  if (redelivered) saved?.takeIf { it.nextRing <= now } else saved ?: delivered
