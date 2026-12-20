package com.harshtandon.alarmmcp.access

import android.content.Context
import android.media.AudioManager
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

  /** Reads the alarm volume again. */
  fun refresh() {}

  /** False when Android refused the change. */
  fun unmute(): Boolean = false
}
