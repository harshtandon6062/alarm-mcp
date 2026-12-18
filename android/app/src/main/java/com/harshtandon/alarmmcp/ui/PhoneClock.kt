package com.harshtandon.alarmmcp.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.ZoneId

/** The phone's current time, zone and 12- or 24-hour setting. */
data class PhoneClock(val now: Instant, val zone: ZoneId, val is24Hour: Boolean)

/** Follows the phone's clock each minute and whenever its time, zone or format changes. */
@Composable
fun rememberPhoneClock(): State<PhoneClock> {
  val context = LocalContext.current
  val clock = remember { mutableStateOf(readPhoneClock(context)) }
  LifecycleStartEffect(context) {
    val receiver =
      object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          val now = readPhoneClock(context)
          clock.value =
            now.copy(zone = zoneAfterChange(intent.getStringExtra(Intent.EXTRA_TIMEZONE), now.zone))
        }
      }
    val changes =
      IntentFilter(Intent.ACTION_TIME_TICK).apply {
        // Android also sends this one when the person switches between 12 and 24 hours.
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
      }
    ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
    clock.value = readPhoneClock(context)
    onStopOrDispose { context.unregisterReceiver(receiver) }
  }
  return clock
}

private fun readPhoneClock(context: Context) =
  PhoneClock(Instant.now(), ZoneId.systemDefault(), DateFormat.is24HourFormat(context))

/**
 * Android tells this process of a zone change and resets the zone it reads in two separate steps,
 * in either order, so the change's own zone comes first. Other changes name no zone.
 */
internal fun zoneAfterChange(broadcastZone: String?, processZone: ZoneId): ZoneId =
  broadcastZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: processZone
