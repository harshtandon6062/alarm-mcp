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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import com.harshtandon.alarmmcp.alarm.Alarm
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Plays the default alarm sound and vibrates while an alarm rings. */
class RingingService : Service() {
  private var player: MediaPlayer? = null
  private var lastStartId = 0
  private val alarms by lazy { (application as AgentAlarmApplication).alarms }
  private val timeouts = Handler(Looper.getMainLooper())
  private val wakeLock by lazy {
    getSystemService(PowerManager::class.java)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentAlarm:ringing")
      .apply { setReferenceCounted(false) }
  }
  private val vibrator by lazy { getSystemService(Vibrator::class.java) }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    lastStartId = startId
    when (intent?.action) {
      ACTION_RING -> ring(checkNotNull(intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_ID)))
      ACTION_SNOOZE -> snooze()
      ACTION_DISMISS -> dismiss()
    }
    return START_REDELIVER_INTENT
  }

  override fun onDestroy() {
    silence()
    super.onDestroy()
  }

  private fun ring(alarmId: String) {
    val alreadyRinging = ringing.value.isNotEmpty()
    val alarm = alarms.find(alarmId)
    if (alarm != null && alarm !in ringing.value) {
      // Android delivers alarms due together in any order, so keep the order of the alarm list.
      val order = alarms.current.value.map { it.id }
      ringingAlarms.value = (ringing.value + alarm).sortedBy { order.indexOf(it.id) }
      // The timeout only counts while the phone is awake, so keep it awake even without a sound.
      wakeLock.acquire(UNATTENDED_MILLIS + 60_000)
      timeouts.postDelayed({ miss(alarm) }, UNATTENDED_MILLIS)
    }
    // Android requires this even when the alarm is gone and there is nothing left to ring.
    ServiceCompat.startForeground(
      this,
      NOTIFICATION_ID,
      notification(ringing.value),
      if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0,
    )
    if (ringing.value.isEmpty()) stopRinging()
    if (alreadyRinging || ringing.value.isEmpty()) return
    vibrate()
    player = playAlarmSound()
  }

  /** Without exact alarm access a snooze could not ring on time, so the alarm keeps ringing. */
  private fun snooze() {
    if (alarms.snooze(ringingIds())) stopRinging()
  }

  private fun dismiss() {
    alarms.dismiss(ringingIds())
    stopRinging()
  }

  /** Alarms that started ringing at different times each get their full ten minutes. */
  private fun miss(alarm: Alarm) {
    alarms.miss(setOf(alarm.id))
    notifyMissedAlarm(this, alarm)
    val stillRinging = ringing.value - alarm
    if (stillRinging.isEmpty()) return stopRinging()
    ringingAlarms.value = stillRinging
    getSystemService(NotificationManager::class.java)
      .notify(NOTIFICATION_ID, notification(stillRinging))
  }

  private fun stopRinging() {
    silence()
    // An alarm that came due meanwhile has a later start, which keeps the service running for it.
    stopSelf(lastStartId)
  }

  private fun silence() {
    player?.release()
    player = null
    vibrator.cancel()
    timeouts.removeCallbacksAndMessages(null)
    wakeLock.release()
    ringingAlarms.value = emptyList()
  }

  private fun ringingIds() = ringing.value.map { it.id }.toSet()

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

  private fun notification(alarms: List<Alarm>): Notification {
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
      .setContentTitle(ringingTitle(resources, alarms.size))
      .setContentText(alarms.mapNotNull { it.label }.joinToString())
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setContentIntent(screen)
      .setFullScreenIntent(screen, true)
      .addAction(
        0,
        getString(if (alarms.size > 1) R.string.snooze_all else R.string.snooze),
        PendingIntent.getService(this, 0, snoozeIntent(this), PendingIntent.FLAG_IMMUTABLE),
      )
      .addAction(
        0,
        getString(if (alarms.size > 1) R.string.dismiss_all else R.string.dismiss),
        PendingIntent.getService(this, 0, dismissIntent(this), PendingIntent.FLAG_IMMUTABLE),
      )
      .build()
  }

  companion object {
    private const val TAG = "RingingService"
    private const val ACTION_RING = "com.harshtandon.alarmmcp.action.RING"
    private const val ACTION_SNOOZE = "com.harshtandon.alarmmcp.action.SNOOZE"
    private const val ACTION_DISMISS = "com.harshtandon.alarmmcp.action.DISMISS"
    private const val CHANNEL_ID = "ringing"
    private const val NOTIFICATION_ID = 1
    private const val UNATTENDED_MILLIS = 10 * 60 * 1_000L
    private val ALARM_AUDIO =
      AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val ringingAlarms = MutableStateFlow(emptyList<Alarm>())

    /** The alarms ringing now. They share one sound, screen and notification. */
    val ringing: StateFlow<List<Alarm>> = ringingAlarms.asStateFlow()

    fun snooze(context: Context) {
      context.startService(snoozeIntent(context))
    }

    fun dismiss(context: Context) {
      context.startService(dismissIntent(context))
    }

    private fun snoozeIntent(context: Context) =
      Intent(context, RingingService::class.java).setAction(ACTION_SNOOZE)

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
