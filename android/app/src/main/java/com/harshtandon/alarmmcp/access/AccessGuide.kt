package com.harshtandon.alarmmcp.access

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.AlarmManagerCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harshtandon.alarmmcp.R

/** What Android may withhold, in the order it is explained. */
private enum class Access(
  @param:StringRes val title: Int,
  @param:StringRes val reason: Int,
  @param:StringRes val action: Int,
  @param:StringRes val limitation: Int,
) {
  ExactAlarms(
    R.string.exact_alarms_title,
    R.string.exact_alarms_reason,
    R.string.allow_exact_alarms,
    R.string.exact_alarms_limitation,
  ),
  Notifications(
    R.string.notifications_title,
    R.string.notifications_reason,
    R.string.continue_action,
    R.string.notifications_limitation,
  ),
  FullScreen(
    R.string.full_screen_title,
    R.string.full_screen_reason,
    R.string.open_settings,
    R.string.full_screen_limitation,
  ),
}

private class AccessState(private val context: Context) {
  private val offered = context.getSharedPreferences("offered_access", Context.MODE_PRIVATE)

  fun isMissing(access: Access): Boolean =
    when (access) {
      Access.ExactAlarms ->
        !AlarmManagerCompat.canScheduleExactAlarms(
          context.getSystemService(AlarmManager::class.java)
        )
      Access.Notifications ->
        Build.VERSION.SDK_INT >= 33 &&
          context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
      // Android opens the ringing screen through a notification, so this needs both.
      Access.FullScreen ->
        Build.VERSION.SDK_INT >= 34 &&
          !isMissing(Access.Notifications) &&
          !context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
    }

  /** Exact alarms block scheduling, so they are offered again. The others are offered once. */
  fun next(after: Access?): Access? =
    Access.entries.firstOrNull {
      (after == null || it > after) &&
        isMissing(it) &&
        (it == Access.ExactAlarms || !offered.getBoolean(it.name, false))
    }

  fun markOffered(access: Access) = offered.edit { putBoolean(access.name, true) }
}

/**
 * Explains each missing permission before asking for it, then calls [onFinished]. Everything can be
 * declined. Shows nothing when there is nothing left to explain.
 */
@Composable
internal fun AccessGuide(onFinished: () -> Unit) {
  val context = LocalContext.current
  val state = remember { AccessState(context) }
  var current by rememberSaveable { mutableStateOf(state.next(after = null)) }
  var declined by rememberSaveable { mutableStateOf(false) }
  var inSettings by rememberSaveable { mutableStateOf(false) }

  val access = current
  if (access == null) {
    LaunchedEffect(Unit) { onFinished() }
    return
  }

  fun advance() {
    current = state.next(after = access)
    declined = false
  }

  fun answered() {
    state.markOffered(access)
    if (state.isMissing(access)) declined = true else advance()
  }

  val notificationRequest = rememberLauncherForActivityResult(RequestPermission()) { answered() }
  LifecycleResumeEffect(access) {
    if (inSettings) {
      inSettings = false
      answered()
    }
    onPauseOrDispose {}
  }

  if (declined) {
    AlertDialog(
      onDismissRequest = ::advance,
      title = { Text(stringResource(access.title)) },
      text = { Text(stringResource(access.limitation)) },
      confirmButton = {
        TextButton(onClick = ::advance) { Text(stringResource(android.R.string.ok)) }
      },
    )
    return
  }
  AlertDialog(
    onDismissRequest = ::answered,
    title = { Text(stringResource(access.title)) },
    text = { Text(stringResource(access.reason)) },
    confirmButton = {
      TextButton(
        onClick = {
          if (access == Access.Notifications) {
            if (Build.VERSION.SDK_INT >= 33) {
              notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          } else {
            inSettings = true
            if (access == Access.ExactAlarms) context.openExactAlarmSettings()
            else context.openFullScreenSettings()
          }
        }
      ) {
        Text(stringResource(access.action))
      }
    },
    dismissButton = { TextButton(onClick = ::answered) { Text(stringResource(R.string.not_now)) } },
  )
}

internal fun Context.openExactAlarmSettings() {
  // Android only reports missing access on versions that have this settings page.
  if (Build.VERSION.SDK_INT < 31) return
  startActivity(
    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri())
  )
}

private fun Context.openFullScreenSettings() {
  if (Build.VERSION.SDK_INT < 34) return
  startActivity(
    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:$packageName".toUri())
  )
}
