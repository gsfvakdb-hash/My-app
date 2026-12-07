package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.local.SecurePreferencesStore
import com.example.data.remote.ApiClientFactory
import com.example.data.repository.ApiResult
import com.example.data.repository.AppRepository

/**
 * Lightweight WorkManager sync worker that keeps user profile/session fresh in the background.
 */
class DashboardSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = SecurePreferencesStore(applicationContext)
        if (!prefs.hasSession()) return Result.success()
        val factory = ApiClientFactory(prefs)
        val repo = AppRepository(applicationContext, prefs, factory)
        return when (repo.getMe()) {
            is ApiResult.Success -> Result.success()
            is ApiResult.Error -> Result.retry()
        }
    }
}
