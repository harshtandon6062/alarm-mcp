package com.harshtandon.alarmmcp.ringing

import com.harshtandon.alarmmcp.alarm.Alarm
import java.time.Instant

/**
 * Rings only an alarm that is still saved, on and due. The receiver checked it, but the person or an
 * assistant may have deleted it, turned it off or ended it before the service started (#129). A
 * first delivery can be an old broadcast after a time change, and a redelivery after a restart can
 * name an alarm that has ended or been snoozed, so the current ring time decides in every case.
 */
internal fun alarmToRing(saved: Alarm?, now: Instant): Alarm? =
  saved?.takeIf { it.enabled && it.nextRing <= now }
