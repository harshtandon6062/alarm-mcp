package com.harshtandon.alarmmcp.ringing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import com.harshtandon.alarmmcp.alarm.Alarms
import java.util.Date

private const val CHANNEL_ID = "missed"
private const val NOTIFICATION_ID = 2

/**
 * Moves alarms that can no longer ring on time to Recent as Missed and tells the person about each
 * one. Never rings late. While exact alarm access is off, each notice explains why and offers the fix.
 */
internal fun reportMissedAlarms(context: Context, alarms: Alarms) {
  val missed = alarms.refreshExactAlarmAccess(RingingService.ringing.value.map { it.id }.toSet())
  val withoutAccess = !alarms.canScheduleExactAlarms.value
  missed.forEach { notifyMissedAlarm(context, it, withoutAccess) }
}

/**
 * Tells the person about an alarm nobody answered. Android drops it if notifications are off. An
 * alarm missed because Android did not allow exact alarms says so and offers to allow them.
 */
internal fun notifyMissedAlarm(context: Context, alarm: Alarm, withoutAccess: Boolean = false) {
  val manager = context.getSystemService(NotificationManager::class.java)
  manager.createNotificationChannel(
    NotificationChannel(
      CHANNEL_ID,
      context.getString(R.string.missed_channel),
      NotificationManager.IMPORTANCE_DEFAULT,
    )
  )
  val time = DateFormat.getTimeFormat(context).format(Date.from(alarm.nextRing))
  val openApp =
    PendingIntent.getActivity(
      context,
      0,
      Intent(context, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE,
    )
  val text = listOfNotNull(time, alarm.label).joinToString(" · ")
  val notification =
    NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm)
      .setContentTitle(context.getString(R.string.missed_alarm))
      .setContentText(text)
      .setContentIntent(openApp)
      .setAutoCancel(true)
  if (withoutAccess && Build.VERSION.SDK_INT >= 31) {
    val reason = context.getString(R.string.missed_without_access)
    val allow =
      PendingIntent.getActivity(
        context,
        0,
        Intent(
          Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
          "package:${context.packageName}".toUri(),
        ),
        PendingIntent.FLAG_IMMUTABLE,
      )
    notification
      .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n$reason"))
      .addAction(0, context.getString(R.string.allow_exact_alarms), allow)
  }
  manager.notify(alarm.id, NOTIFICATION_ID, notification.build())
}
