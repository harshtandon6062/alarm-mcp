package com.harshtandon.alarmmcp.ringing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.R
import com.harshtandon.alarmmcp.alarm.Alarm
import java.util.Date

private const val CHANNEL_ID = "missed"
private const val NOTIFICATION_ID = 2

/** Tells the person about an alarm nobody answered. Android drops it if notifications are off. */
internal fun notifyMissedAlarm(context: Context, alarm: Alarm) {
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
  val notification =
    NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm)
      .setContentTitle(context.getString(R.string.missed_alarm))
      .setContentText(listOfNotNull(time, alarm.label).joinToString(" · "))
      .setContentIntent(openApp)
      .setAutoCancel(true)
      .build()
  manager.notify(alarm.id, NOTIFICATION_ID, notification)
}
