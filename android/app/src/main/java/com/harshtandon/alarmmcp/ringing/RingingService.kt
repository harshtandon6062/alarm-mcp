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
import androidx.core.os.HandlerCompat
import com.harshtandon.alarmmcp.AgentAlarmApplication
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Plays the default alarm sound and vibrates while an alarm rings. */
class RingingService : Service() {
  private var player: MediaPlayer? = null
  private var lastStartId = 0
  private var keeping = false
  private val alarms by lazy { (application as AgentAlarmApplication).alarms }
  private val starts by lazy { RingStarts(this) }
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
    val redelivered = flags and START_FLAG_REDELIVERY != 0
    when (intent?.action) {
      ACTION_RING -> ring(listOf(deliveredAlarm(intent)), redelivered)
      ACTION_KEEP -> keep(intent, redelivered)
      ACTION_SNOOZE -> snooze()
      ACTION_DISMISS -> dismiss()
    }
    return START_REDELIVER_INTENT
  }

  override fun onDestroy() {
    silence()
    super.onDestroy()
  }

  private fun ring(requests: List<Alarm>, redelivered: Boolean) {
    // Android restarts the app after withdrawing exact alarm access and repeats the request. A
    // foreground start is then refused, so the alarm is reported missed instead of ringing.
    if (redelivered && ringing.value.isEmpty() && !alarms.hasExactAlarmAccess()) {
      reportMissedAlarms(this, alarms)
      return stopRinging()
    }
    val alreadyRinging = ringing.value.isNotEmpty()
    for (delivered in requests) {
      val alarm = alarmToRing(alarms.find(delivered.id), delivered, redelivered, Instant.now())
      if (alarm != null && alarm !in ringing.value) {
        // Android delivers alarms due together in any order, so keep the order of the alarm list.
        val order = alarms.current.value.map { it.id }
        ringingAlarms.value = (ringing.value + alarm).sortedBy { order.indexOf(it.id) }
        // After Android restarts the app, the ten minutes still count from the first ring (#119).
        val now = starts.now()
        val start = ringStart(starts[alarm.id], now, redelivered)
        if (start == now) starts[alarm.id] = start
        val left = millisUntilMissed(start, now)
        // The timeout only counts while the phone is awake, so keep it awake even without a sound.
        wakeLock.acquire(UNATTENDED_MILLIS + 60_000)
        HandlerCompat.postDelayed(timeouts, { miss(alarm) }, alarm, left)
      }
    }
    if (ringing.value.isNotEmpty()) keepRequestRecent()
    // Android repeats the request after it restarts the app. With nothing due it needs no
    // foreground service, which Android refuses anyway once exact alarm access is gone.
    if (redelivered && ringing.value.isEmpty()) return stopRinging()
    // A first request requires this even when the alarm is gone and there is nothing to ring.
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

  /**
   * Android restarts a stopped service only after twice the time it has held its oldest request.
   * Withdrawing exact alarm access stops the app, so after a long ring the missed alarm notice
   * would wait many minutes. A fresh request that names every ringing alarm replaces the older
   * ones every few seconds, and Android repeats it soon after a stop.
   */
  private fun keepRequestRecent() {
    if (keeping) return
    keeping = true
    HandlerCompat.postDelayed(timeouts, ::renewRequest, KEEP_TOKEN, KEEP_MILLIS)
  }

  private fun renewRequest() {
    keeping = false
    if (ringing.value.isEmpty()) return
    val ids = ArrayList(ringing.value.map { it.id })
    try {
      startService(
        Intent(this, RingingService::class.java)
          .setAction(ACTION_KEEP)
          .putStringArrayListExtra(EXTRA_ALARM_IDS, ids)
          .putExtra(EXTRA_REPLACES, lastStartId)
      )
    } catch (refused: IllegalStateException) {
      // Android may refuse once the alarms have just ended. The older requests then stay.
      Log.w(TAG, "Could not renew the ringing request", refused)
    }
    keepRequestRecent()
  }

  private fun keep(intent: Intent, redelivered: Boolean) {
    val ids = intent.getStringArrayListExtra(EXTRA_ALARM_IDS).orEmpty()
    if (redelivered) {
      // Android restarted the app while these alarms rang.
      return ring(ids.map { Alarm(id = it, scheduledAt = Instant.EPOCH) }, redelivered = true)
    }
    // This request names every alarm that rang when it was sent, so Android may forget the older
    // ones. The service keeps running, because this request is newer than the one it ends.
    stopSelfResult(intent.getIntExtra(EXTRA_REPLACES, 0))
    if (ringing.value.isEmpty()) stopRinging()
  }

  /** An alarm that Android would not ring again on time keeps ringing. */
  private fun snooze() {
    val snoozed = alarms.snooze(ringingIds())
    stopRinging(ringing.value.filter { it.id in snoozed })
  }

  private fun dismiss() {
    alarms.dismiss(ringingIds())
    stopRinging()
  }

  /** Alarms that started ringing at different times each get their full ten minutes. */
  private fun miss(alarm: Alarm) {
    alarms.miss(setOf(alarm.id))
    notifyMissedAlarm(this, alarm)
    stopRinging(listOf(alarm))
  }

  private fun stopRinging(ended: List<Alarm>) {
    ended.forEach { timeouts.removeCallbacksAndMessages(it) }
    starts.forget(ended.map { it.id })
    val stillRinging = ringing.value - ended.toSet()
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
    endAlarmOutputs(
      stopVibration = { vibrator.cancel() },
      stopSound = {
        player?.release()
        player = null
      },
    )
    timeouts.removeCallbacksAndMessages(null)
    keeping = false
    wakeLock.release()
    // Nothing rings any more, so no start is needed after a restart.
    starts.forgetAll()
    ringingAlarms.value = emptyList()
  }

  private fun ringingIds() = ringing.value.map { it.id }.toSet()

  /**
   * Falls back to other default sounds because the person's alarm sound may be missing, then to
   * the app's own sound. A new phone has no default sounds until it has scanned them (#66).
   */
  private fun playAlarmSound(): MediaPlayer? =
    sequenceOf(
        RingtoneManager.TYPE_ALARM,
        RingtoneManager.TYPE_RINGTONE,
        RingtoneManager.TYPE_NOTIFICATION,
      )
      .firstNotNullOfOrNull(::playDefaultSound) ?: playOwnSound()

  private fun playDefaultSound(type: Int): MediaPlayer? {
    val uri = RingtoneManager.getActualDefaultRingtoneUri(this, type) ?: return null
    return play(this, "Default sound of type $type") { setDataSource(this@RingingService, uri) }
  }

  private fun playOwnSound(): MediaPlayer? {
    Log.w(TAG, "No default sound plays, so the app's own sound does")
    return play(this, "The app's own sound") {
      resources.openRawResourceFd(R.raw.fallback_alarm).use { setDataSource(it) }
    }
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
    private const val ACTION_KEEP = "com.harshtandon.alarmmcp.action.KEEP"
    private const val EXTRA_ALARM_IDS = "com.harshtandon.alarmmcp.extra.ALARM_IDS"
    private const val EXTRA_REPLACES = "com.harshtandon.alarmmcp.extra.REPLACES"
    private const val KEEP_MILLIS = 5_000L
    private val KEEP_TOKEN = Any()
    private const val EXTRA_SCHEDULED_AT = "com.harshtandon.alarmmcp.extra.SCHEDULED_AT"
    private const val EXTRA_LABEL = "com.harshtandon.alarmmcp.extra.LABEL"
    private const val CHANNEL_ID = "ringing"
    private const val NOTIFICATION_ID = 1
    private val ALARM_AUDIO =
      AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    internal fun play(
      context: Context,
      sound: String,
      setSource: MediaPlayer.() -> Unit,
    ): MediaPlayer? {
      val candidate = MediaPlayer()
      try {
        candidate.setAudioAttributes(ALARM_AUDIO)
        candidate.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
        candidate.setSource()
        candidate.isLooping = true
        candidate.prepare()
        candidate.start()
        return candidate
      } catch (error: IOException) {
        // Only the failure's kind: its message and causes can name the user's sound file.
        Log.w(TAG, "$sound is unavailable (${error.javaClass.simpleName})")
      } catch (error: SecurityException) {
        Log.w(TAG, "$sound is not readable (${error.javaClass.simpleName})")
      }
      candidate.release()
      return null
    }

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

    fun ring(context: Context, alarm: Alarm) {
      ContextCompat.startForegroundService(
        context,
        Intent(context, RingingService::class.java)
          .setAction(ACTION_RING)
          .putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarm.id)
          .putExtra(EXTRA_SCHEDULED_AT, alarm.scheduledAt.toEpochMilli())
          .putExtra(EXTRA_LABEL, alarm.label),
      )
    }

    private fun deliveredAlarm(intent: Intent) =
      Alarm(
        id = checkNotNull(intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_ID)),
        scheduledAt = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_SCHEDULED_AT, 0)),
        label = intent.getStringExtra(EXTRA_LABEL),
      )
  }
}
