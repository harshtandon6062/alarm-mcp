package com.harshtandon.alarmmcp.delivery

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.harshtandon.alarmmcp.BuildConfig
import com.harshtandon.alarmmcp.pairing.PairingClient
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val REVOKE = "revoke"

/**
 * Tells the Worker about disconnections made while it could not be reached. The assistant is
 * already blocked on this phone. Every fetch also sends them first.
 */
class RevocationWorker(context: Context, parameters: WorkerParameters) :
  Worker(context, parameters) {
  override fun doWork(): Result =
    try {
      PairingClient(BuildConfig.WORKER_ORIGIN, applicationContext.noBackupFilesDir)
        .sendRevocations()
      Result.success()
    } catch (_: IOException) {
      // The server may still allow access until it hears, so keep trying with growing gaps.
      Result.retry()
    }
}

/** Sends waiting disconnections once the phone is online. */
internal fun sendRevocations(context: Context) {
  if (BuildConfig.WORKER_ORIGIN.isEmpty()) return
  val request =
    OneTimeWorkRequestBuilder<RevocationWorker>()
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
      .build()
  WorkManager.getInstance(context).enqueueUniqueWork(REVOKE, ExistingWorkPolicy.REPLACE, request)
}
