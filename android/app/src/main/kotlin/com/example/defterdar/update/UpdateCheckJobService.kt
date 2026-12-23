package com.example.defterdar.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.defterdar.data.DefterdarApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android'in yerleşik JobScheduler altyapısıyla 6 saatte bir sessiz sürüm kontrolü yapar.
 * Harici WorkManager/Room bağımlılığı taşımadığı için R8/ProGuard altında sıfır çökme riskiyle çalışır.
 */
class UpdateCheckJobService : JobService() {

    private var scope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = jobScope
        jobScope.launch {
            try {
                val prefs = applicationContext.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE)
                val savedUrl = prefs.getString("server_url", null)
                val baseUrl = if (!savedUrl.isNullOrBlank()) savedUrl else DefterdarApi.baseUrl

                val res = UpdateManager.fetchLatestRelease(baseUrl = baseUrl, force = false)
                res.onSuccess { info ->
                    if (UpdateManager.isUpdateAvailable(info)) {
                        val lastNotified = UpdateManager.getLastNotifiedVersion(applicationContext)
                        if (info.versionCode > lastNotified) {
                            if (NotificationHelper.showUpdateNotification(applicationContext, info)) {
                                UpdateManager.markVersionNotified(applicationContext, info.versionCode)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Arka plan kontrolü sessiz kalmalı
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        scope?.cancel()
        scope = null
        return true
    }

    companion object {
        private const val JOB_ID = 10107
        private const val INTERVAL_MS = 6L * 60L * 60L * 1000L

        fun schedulePeriodic(context: Context) {
            runCatching {
                NotificationHelper.ensureChannels(context)
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                if (scheduler.getPendingJob(JOB_ID) != null) return
                val component = ComponentName(context, UpdateCheckJobService::class.java)
                val job = JobInfo.Builder(JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(INTERVAL_MS)
                    .build()
                scheduler.schedule(job)
            }
        }
    }
}
