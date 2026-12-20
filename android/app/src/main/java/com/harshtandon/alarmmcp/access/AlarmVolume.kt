package com.harshtandon.alarmmcp.access

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the app reads and changes of Android's alarm volume. */
interface AlarmStream {
  val volume: Int
  val maxVolume: Int
  val isMuted: Boolean

  /** Unmutes the alarm volume and sets it to [index], showing Android's own volume slider. */
  fun unmuteTo(index: Int)
}

internal class AndroidAlarmStream(context: Context) : AlarmStream {
  private val audio = context.getSystemService(AudioManager::class.java)

  override val volume: Int
    get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)

  override val maxVolume: Int
    get() = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)

  override val isMuted: Boolean
    get() = audio.isStreamMute(AudioManager.STREAM_ALARM)

  override fun unmuteTo(index: Int) {
    audio.adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0)
    audio.setStreamVolume(AudioManager.STREAM_ALARM, index, AudioManager.FLAG_SHOW_UI)
  }
}

/**
 * Whether the phone's alarm volume is muted, which would make every alarm ring silently (#104).
 * Never changes the volume unless the person asks with [unmute].
 */
class AlarmVolume(@Volatile internal var stream: AlarmStream) {
  private val state = MutableStateFlow(false)
  val muted: StateFlow<Boolean> = state.asStateFlow()

  /** Reads the alarm volume again. Reading it never stops the app. */
  fun refresh() {
    state.value = runCatching { stream.isMuted || stream.volume <= 0 }.getOrDefault(false)
  }

  /**
   * Sets the alarm volume to 11/16 of its range, the level Android starts with and Google Clock
   * restores. False when Android refused the change, for example under Do Not Disturb.
   */
  fun unmute(): Boolean {
    val done =
      runCatching { stream.unmuteTo(Math.round(stream.maxVolume * 11f / 16f)) }.isSuccess
    refresh()
    return done
  }
}

private val VOLUME_CHANGES =
  IntentFilter().apply {
    // Android announces every volume and mute change to apps that are running.
    addAction("android.media.VOLUME_CHANGED_ACTION")
    addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
  }

/** Reads the alarm volume now and whenever Android changes it, until the receiver is removed. */
internal fun Context.watchAlarmVolume(volume: AlarmVolume): BroadcastReceiver {
  val receiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) = volume.refresh()
    }
  ContextCompat.registerReceiver(this, receiver, VOLUME_CHANGES, ContextCompat.RECEIVER_NOT_EXPORTED)
  volume.refresh()
  return receiver
}

internal fun Context.openSoundSettings() {
  try {
    startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
  } catch (_: ActivityNotFoundException) {
    // No Sound settings on this phone. The banner stays.
  }
}
