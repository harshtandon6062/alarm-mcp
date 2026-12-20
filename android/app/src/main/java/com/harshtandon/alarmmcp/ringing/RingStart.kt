package com.harshtandon.alarmmcp.ringing

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit

/** How long an alarm rings unattended before it is reported missed. */
internal const val UNATTENDED_MILLIS = 10 * 60 * 1_000L

/**
 * When an alarm started ringing, on the clock that counts from the phone's start. That clock keeps
 * counting when the app restarts, and changing the phone's time does not move it (#119).
 */
internal data class RingStart(val boot: Int, val elapsedMillis: Long)

/**
 * A request that Android repeats after it restarted the app keeps the alarm's first start, so the
 * ten minutes are not counted again. A new ring, such as a snoozed alarm ringing again, starts
 * them afresh. A start from before the phone restarted means nothing now.
 */
internal fun ringStart(saved: RingStart?, now: RingStart, redelivered: Boolean): RingStart =
  saved?.takeIf {
    redelivered && it.boot == now.boot && it.elapsedMillis <= now.elapsedMillis
  } ?: now

/** How long the alarm may still ring before it is reported missed. */
internal fun millisUntilMissed(start: RingStart, now: RingStart): Long =
  (start.elapsedMillis + UNATTENDED_MILLIS - now.elapsedMillis).coerceIn(0, UNATTENDED_MILLIS)

/** Each ringing alarm's start, kept where the app finds it again after Android restarts it. */
internal class RingStarts(context: Context) {
  private val resolver = context.contentResolver
  private val saved = context.getSharedPreferences("ring_starts", Context.MODE_PRIVATE)

  fun now() =
    RingStart(
      Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0),
      SystemClock.elapsedRealtime(),
    )

  operator fun get(id: String): RingStart? {
    val parts = saved.getString(id, null)?.split(':') ?: return null
    val boot = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val elapsed = parts.getOrNull(1)?.toLongOrNull() ?: return null
    return RingStart(boot, elapsed)
  }

  /** Written at once, because Android may stop the app at any moment while it rings. */
  operator fun set(id: String, start: RingStart) {
    saved.edit(commit = true) { putString(id, "${start.boot}:${start.elapsedMillis}") }
  }

  fun forget(ids: Collection<String>) {
    if (ids.isEmpty()) return
    saved.edit(commit = true) { ids.forEach { remove(it) } }
  }

  fun forgetAll() {
    saved.edit(commit = true) { clear() }
  }
}
