package com.harshtandon.alarmmcp.ringing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.R
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Plays the default alarm sound and vibrates while an alarm rings. */
class RingingService : Service() {
  private var player: MediaPlayer? = null
  private val vibrator by lazy { getSystemService(Vibrator::class.java) }
  private val ringingAlarmIds = mutableSetOf<String>()

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_RING -> ring(checkNotNull(intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_ID)))
      ACTION_DISMISS -> dismiss()
    }
    return START_REDELIVER_INTENT
  }

  override fun onDestroy() {
    player?.release()
    player = null
    vibrator.cancel()
    ringing.value = false
    super.onDestroy()
  }

  private fun ring(alarmId: String) {
    ServiceCompat.startForeground(
      this,
      NOTIFICATION_ID,
      notification(),
      if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0,
    )
    val alreadyRinging = ringingAlarmIds.isNotEmpty()
    ringingAlarmIds += alarmId
    if (alreadyRinging) return
    ringing.value = true
    vibrate()
    player = playAlarmSound()
  }

  private fun dismiss() {
    (application as AgentAlarmApplication).alarms.dismiss(ringingAlarmIds)
    stopSelf()
  }

  /** Falls back to other default sounds because the person's alarm sound may be missing. */
  private fun playAlarmSound(): MediaPlayer? =
    sequenceOf(
        RingtoneManager.TYPE_ALARM,
        RingtoneManager.TYPE_RINGTONE,
        RingtoneManager.TYPE_NOTIFICATION,
      )
      .firstNotNullOfOrNull(::playDefaultSound)

  private fun playDefaultSound(type: Int): MediaPlayer? {
    val uri = RingtoneManager.getActualDefaultRingtoneUri(this, type) ?: return null
    val candidate = MediaPlayer()
    try {
      candidate.setAudioAttributes(ALARM_AUDIO)
      candidate.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
      candidate.setDataSource(this, uri)
      candidate.isLooping = true
      candidate.prepare()
      candidate.start()
      return candidate
    } catch (error: IOException) {
      Log.w(TAG, "Default sound of type $type is unavailable", error)
    } catch (error: SecurityException) {
      Log.w(TAG, "Default sound of type $type is not readable", error)
    }
    candidate.release()
    return null
  }

  private fun vibrate() {
    val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0)
    if (Build.VERSION.SDK_INT >= 33) {
      vibrator.vibrate(
        effect,
        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
      )
    } else {
      @Suppress("DEPRECATION") vibrator.vibrate(effect, ALARM_AUDIO)
    }
  }

  private fun notification(): Notification {
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(
        NotificationChannel(
            CHANNEL_ID,
            getString(R.string.ringing_channel),
            NotificationManager.IMPORTANCE_HIGH,
          )
          .apply { setSound(null, null) }
      )
    val screen =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, RingingActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm)
      .setContentTitle(getString(R.string.alarm_ringing))
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setContentIntent(screen)
      .setFullScreenIntent(screen, true)
      .addAction(
        0,
        getString(R.string.dismiss),
        PendingIntent.getService(this, 0, dismissIntent(this), PendingIntent.FLAG_IMMUTABLE),
      )
      .build()
  }

  companion object {
    private const val TAG = "RingingService"
    private const val ACTION_RING = "com.harshtandon.alarmmcp.action.RING"
    private const val ACTION_DISMISS = "com.harshtandon.alarmmcp.action.DISMISS"
    private const val CHANNEL_ID = "ringing"
    private const val NOTIFICATION_ID = 1
    private val ALARM_AUDIO =
      AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val ringing = MutableStateFlow(false)

    /** Whether an alarm is ringing now. */
    val isRinging: StateFlow<Boolean> = ringing.asStateFlow()

    fun dismiss(context: Context) {
      context.startService(dismissIntent(context))
    }

    private fun dismissIntent(context: Context) =
      Intent(context, RingingService::class.java).setAction(ACTION_DISMISS)

    fun ring(context: Context, alarmId: String) {
      ContextCompat.startForegroundService(
        context,
        Intent(context, RingingService::class.java)
          .setAction(ACTION_RING)
          .putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId),
      )
    }
  }
}
