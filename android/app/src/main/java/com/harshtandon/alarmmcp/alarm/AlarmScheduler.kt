package com.harshtandon.alarmmcp.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.AlarmManagerCompat
import androidx.core.net.toUri
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.ringing.AlarmReceiver

internal interface AlarmScheduler {
  fun canScheduleExactAlarms(): Boolean
  fun schedule(alarm: Alarm)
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
      AlarmManager.AlarmClockInfo(alarm.scheduledAt.toEpochMilli(), showIntent),
      ringIntent(alarm.id),
    )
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
}
