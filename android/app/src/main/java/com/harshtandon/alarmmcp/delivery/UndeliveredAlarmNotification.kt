package com.harshtandon.alarmmcp.delivery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import com.harshtandon.alarmmcp.MainActivity
import com.harshtandon.alarmmcp.R
import java.time.Instant
import java.util.Date

private const val CHANNEL_ID = "undelivered"
private const val NOTIFICATION_ID = 3

/**
 * Tells the person once that an assistant's alarm was never set, because the phone confirmed after
 * the request's deadline that it never received it (#19). Only this verified non-delivery is
 * reported: a request still unconfirmed proves nothing. Android drops it if notifications are off.
 */
internal fun notifyAlarmNotDelivered(context: Context, requestId: String, scheduledAt: Instant) {
  val manager = context.getSystemService(NotificationManager::class.java)
  manager.createNotificationChannel(
    NotificationChannel(
      CHANNEL_ID,
      context.getString(R.string.undelivered_channel),
      NotificationManager.IMPORTANCE_DEFAULT,
    )
  )
  val date = Date.from(scheduledAt)
  val time = DateFormat.getMediumDateFormat(context).format(date) + " " +
    DateFormat.getTimeFormat(context).format(date)
  val openApp =
    PendingIntent.getActivity(
      context,
      0,
      Intent(context, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE,
    )
  val text = context.getString(R.string.alarm_not_delivered, time)
  val notification =
    NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_alarm)
      .setContentTitle(context.getString(R.string.alarm_not_set))
      .setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(text))
      .setContentIntent(openApp)
      .setAutoCancel(true)
      .build()
  manager.notify(requestId, NOTIFICATION_ID, notification)
}
