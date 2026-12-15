package com.docvault.app.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.docvault.app.DocVaultApplication
import java.util.concurrent.TimeUnit

class DriveSyncWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as DocVaultApplication
    val settings = app.container.preferences.getCurrent()
    if (settings.driveFolderId.isNullOrBlank()) {
      return Result.success()
    }
    return when (val outcome = app.container.syncEngine.syncSilently()) {
      is SyncState.Success -> Result.success()
      is SyncState.NeedsAuth -> Result.failure()
      is SyncState.Error -> if (runAttemptCount < 3) Result.retry() else Result.failure()
      else -> Result.success()
    }
  }

  companion object {
    private const val PERIODIC_WORK_NAME = "docvault_periodic_drive_sync"
    private const val IMMEDIATE_WORK_NAME = "docvault_immediate_drive_sync"

    fun enqueueImmediateSync(context: Context, wifiOnly: Boolean) {
      val constraints =
        Constraints.Builder()
          .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
          .build()
      val request =
        OneTimeWorkRequestBuilder<DriveSyncWorker>()
          .setConstraints(constraints)
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
          .build()
      WorkManager.getInstance(context)
        .enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun schedulePeriodicSync(context: Context, enabled: Boolean, wifiOnly: Boolean) {
      val wm = WorkManager.getInstance(context)
      if (!enabled) {
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        return
      }
      val constraints =
        Constraints.Builder()
          .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
          .build()
      val request =
        PeriodicWorkRequestBuilder<DriveSyncWorker>(6, TimeUnit.HOURS)
          .setConstraints(constraints)
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
          .build()
      wm.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
  }
}
