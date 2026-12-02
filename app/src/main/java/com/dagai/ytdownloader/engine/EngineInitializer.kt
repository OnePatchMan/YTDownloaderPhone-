package com.dagai.ytdownloader.engine

import android.content.Context
import com.dagai.ytdownloader.model.YtDlpVersionUtils
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thread-safe, idempotent initializer and updater for bundled `yt-dlp` and `ffmpeg` runtimes.
 */
object EngineInitializer {
    private val initMutex = Mutex()
    private val updateMutex = Mutex()

    @Volatile
    private var initialized = false

    suspend fun ensureInitialized(context: Context) {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return@withLock
            val appCtx = context.applicationContext
            YoutubeDL.getInstance().init(appCtx)
            FFmpeg.getInstance().init(appCtx)
            initialized = true
        }
    }

    /**
     * Automatically updates `yt-dlp` when the bundled or cached version is older than 30 days.
     */
    suspend fun ensureUpToDateIfOutdated(
        context: Context,
        onUpdating: ((String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)

        val currentVersion = YoutubeDL.getInstance().version(appCtx)
        if (!YtDlpVersionUtils.isVersionOutdated(currentVersion)) return

        updateMutex.withLock {
            val rechecked = YoutubeDL.getInstance().version(appCtx)
            if (!YtDlpVersionUtils.isVersionOutdated(rechecked)) return@withLock

            onUpdating?.invoke(
                "Обновление устаревшего yt-dlp (${rechecked ?: "встроенная версия"})..."
            )
            updateWithRetry(appCtx)
        }
    }

    suspend fun updateYtDlp(context: Context): YoutubeDL.UpdateStatus? {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        return updateMutex.withLock {
            updateWithRetry(appCtx)
        }
    }

    fun currentVersion(context: Context): String? =
        runCatching { YoutubeDL.getInstance().version(context.applicationContext) }.getOrNull()

    private fun updateWithRetry(appCtx: Context): YoutubeDL.UpdateStatus? {
        var lastError: Throwable? = null
        repeat(2) {
            try {
                return YoutubeDL.getInstance().updateYoutubeDL(
                    appCtx,
                    YoutubeDL.UpdateChannel.STABLE
                )
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("Не удалось обновить yt-dlp")
    }
}
