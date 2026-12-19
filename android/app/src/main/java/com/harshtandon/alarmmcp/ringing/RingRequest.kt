package com.harshtandon.alarmmcp.ringing

import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant

/**
 * A first delivery can be an old broadcast after a time change. Check the current ring time
 * even then. A redelivery after a restart also requires the alarm to still exist.
 */
internal fun alarmToRing(saved: Alarm?, delivered: Alarm, redelivered: Boolean, now: Instant): Alarm? {
  val alarm = if (redelivered) saved else saved ?: delivered
  return alarm?.takeIf { it.nextRing <= now }
}
