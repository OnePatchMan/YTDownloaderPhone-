package com.dagai.ytdownloader

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import com.dagai.ytdownloader.engine.EngineInitializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YTDownloaderApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        createNotificationChannels()
        appScope.launch {
            runCatching { EngineInitializer.ensureUpToDateIfOutdated(this@YTDownloaderApp) }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val progressChannel = NotificationChannel(
                CHANNEL_DOWNLOAD_PROGRESS,
                getString(R.string.channel_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_progress_desc)
                setShowBadge(false)
            }

            val resultChannel = NotificationChannel(
                CHANNEL_DOWNLOAD_RESULT,
                getString(R.string.channel_result_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.channel_result_desc)
            }

            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(resultChannel)
        }
    }

    companion object {
        const val CHANNEL_DOWNLOAD_PROGRESS = "ytdl_download_progress"
        const val CHANNEL_DOWNLOAD_RESULT = "ytdl_download_result"
    }
}
