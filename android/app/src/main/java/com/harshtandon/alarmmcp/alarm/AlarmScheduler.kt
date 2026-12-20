package com.harshtandon.alarmmcp.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.AlarmManagerCompat
import androidx.core.net.toUri
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.ringing.AlarmReceiver
import com.harshtandon.alarmmcp.ringing.DueCheckReceiver
import java.time.Instant

internal interface AlarmScheduler {
  fun canScheduleExactAlarms(): Boolean

  fun schedule(alarm: Alarm)

  /** Replaces a disabled alarm's ring with a silent broadcast soon after its time. */
  fun scheduleSkip(alarm: Alarm)

  /**
   * Silent broadcasts soon after an alarm's time, which Android delivers even without exact alarm
   * access and even in Doze. If access is gone by then, the alarm is reported missed instead of
   * waiting silently.
   */
  fun scheduleDueCheck(alarm: Alarm) {}

  /**
   * One more silent check at [at], for an alarm whose ring Android may have lost while exact alarm
   * access was off but that was too recent to report when access came back (#130).
   */
  fun scheduleFollowUpCheck(alarm: Alarm, at: Instant) {}

  fun cancel(id: String)
}

/** Registers alarms with Android so they ring even when the app is not running. */
internal class AndroidAlarmScheduler(private val context: Context) : AlarmScheduler {
  private val alarmManager = context.getSystemService(AlarmManager::class.java)

  override fun canScheduleExactAlarms(): Boolean = AlarmManagerCompat.canScheduleExactAlarms(alarmManager)

  override fun schedule(alarm: Alarm) {
    val showIntent =
      PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
      )
    alarmManager.setAlarmClock(
      AlarmManager.AlarmClockInfo(alarm.nextRing.toEpochMilli(), showIntent),
      ringIntent(alarm.id),
    )
    // Withdrawing access drops the ring but not this check. The ring must never wait for it.
    try {
      scheduleDueCheck(alarm)
    } catch (failure: Exception) {
      Log.e("AgentAlarm", "Due check registration failed (${failure.javaClass.simpleName})")
    }
  }

  override fun scheduleDueCheck(alarm: Alarm) = checkAt(alarm, alarm.nextRing)

  /** Moves the alarm's own checks later, which is all a follow-up needs (#130). */
  override fun scheduleFollowUpCheck(alarm: Alarm, at: Instant) = checkAt(alarm, at)

  private fun checkAt(alarm: Alarm, at: Instant) {
    // Both wake the phone. The window check comes within ten minutes, but Doze holds it back, so a
    // second check that Android runs in Doze comes within an hour of the alarm's time (#100).
    alarmManager.setWindow(
      AlarmManager.RTC_WAKEUP,
      at.toEpochMilli(),
      SKIP_WINDOW_MILLIS,
      dueCheckIntent(alarm.id),
    )
    alarmManager.setAndAllowWhileIdle(
      AlarmManager.RTC_WAKEUP,
      at.toEpochMilli(),
      dozeCheckIntent(alarm.id),
    )
  }

  override fun scheduleSkip(alarm: Alarm) {
    // Android can refuse the new broadcast, so never leave the ring waiting for it.
    cancel(alarm.id)
    alarmManager.setWindow(
      AlarmManager.RTC,
      alarm.nextRing.toEpochMilli(),
      SKIP_WINDOW_MILLIS,
      ringIntent(alarm.id),
    )
  }

  override fun cancel(id: String) {
    alarmManager.cancel(ringIntent(id))
    alarmManager.cancel(dueCheckIntent(id))
    alarmManager.cancel(dozeCheckIntent(id))
  }

  private fun ringIntent(alarmId: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, AlarmReceiver::class.java)
        .setData("agentalarm://alarm/$alarmId".toUri())
        .putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  private fun dueCheckIntent(alarmId: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, DueCheckReceiver::class.java).setData("agentalarm://check/$alarmId".toUri()),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  private fun dozeCheckIntent(alarmId: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, DueCheckReceiver::class.java).setData("agentalarm://doze-check/$alarmId".toUri()),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  private companion object {
    /** The shortest window Android honours without exact alarm access. */
    const val SKIP_WINDOW_MILLIS = 10 * 60 * 1_000L
  }
}
