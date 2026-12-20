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
import com.harshtandon.alarmmcp.alarm.Receipt
import java.time.Instant
import java.util.Date

private const val CHANNEL_ID = "undelivered"
private const val NOTIFICATION_ID = 3

/**
 * Tells the person once that an assistant's alarm was never set, because the phone confirmed after
 * the request's deadline that it never received it (#19). Only this verified non-delivery is
 * reported: a request still unconfirmed proves nothing. Android drops it if notifications are off.
 */
internal fun notifyAlarmNotDelivered(context: Context, requestId: String, scheduledAt: Instant) =
  notifyAlarmNotSet(context, requestId, R.string.alarm_not_delivered, scheduledAt)

/** Tells the person that a limit kept an assistant's alarm from being set (#128, #145). */
internal fun notifyAlarmRefused(
  context: Context,
  requestId: String,
  scheduledAt: Instant,
  refusal: Receipt.Refusal,
) =
  notifyAlarmNotSet(
    context,
    requestId,
    when (refusal) {
      Receipt.Refusal.AssistantLimit -> R.string.alarm_refused_assistant_limit
      Receipt.Refusal.PhoneFull -> R.string.alarm_refused_phone_full
    },
    scheduledAt,
  )

/** One notice per request: a repeat replaces it instead of adding another. */
private fun notifyAlarmNotSet(context: Context, requestId: String, why: Int, scheduledAt: Instant) {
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
  val text = context.getString(why, time)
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
