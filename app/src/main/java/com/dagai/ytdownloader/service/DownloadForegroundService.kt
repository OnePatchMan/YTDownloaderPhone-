package com.dagai.ytdownloader.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dagai.ytdownloader.R
import com.dagai.ytdownloader.YTDownloaderApp
import com.dagai.ytdownloader.engine.EngineInitializer
import com.dagai.ytdownloader.model.AudioQuality
import com.dagai.ytdownloader.model.DownloadItem
import com.dagai.ytdownloader.model.DownloadStatus
import com.dagai.ytdownloader.model.MediaFormat
import com.dagai.ytdownloader.model.VideoQuality
import com.dagai.ytdownloader.model.YtDlpOptionsBuilder
import com.dagai.ytdownloader.storage.MediaStorageHelper
import com.dagai.ytdownloader.ui.MainActivity
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground service that executes YouTube downloads reliably even when the app is minimized
 * or the screen is turned off.
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var activeProcessId: String? = null
    private var workerStarted = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground(buildProgressNotification("Подготовка загрузки...", 0, true, null))

        when (intent?.action) {
            ACTION_ENQUEUE -> handleEnqueue(intent)
            ACTION_CANCEL -> handleCancel(intent.getStringExtra(EXTRA_TASK_ID))
            ACTION_UPDATE_ENGINE -> handleEngineUpdate()
        }

        return START_NOT_STICKY
    }

    private fun ensureForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_PROGRESS_ID, notification)
        }
    }

    private fun handleEnqueue(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        val formatName = intent.getStringExtra(EXTRA_FORMAT) ?: MediaFormat.MP4.name
        val videoQualityName = intent.getStringExtra(EXTRA_VIDEO_QUALITY) ?: VideoQuality.BEST.name
        val audioQualityName = intent.getStringExtra(EXTRA_AUDIO_QUALITY) ?: AudioQuality.BEST.name

        val format = runCatching { MediaFormat.valueOf(formatName) }.getOrDefault(MediaFormat.MP4)
        val videoQuality = runCatching { VideoQuality.valueOf(videoQualityName) }
            .getOrDefault(VideoQuality.BEST)
        val audioQuality = runCatching { AudioQuality.valueOf(audioQualityName) }
            .getOrDefault(AudioQuality.BEST)

        val qualityLabel = when (format) {
            MediaFormat.MP4 -> videoQuality.label
            MediaFormat.MP3 -> audioQuality.label
        }

        val id = UUID.randomUUID().toString()
        val item = DownloadItem(
            id = id,
            url = url,
            title = url,
            format = format,
            qualityLabel = qualityLabel,
            videoQuality = videoQuality,
            audioQuality = audioQuality,
            status = DownloadStatus.QUEUED,
            statusDetail = "В очереди..."
        )

        DownloadStateStore.addOrPrepend(item)
        startWorkerIfNeeded()
        queue.trySend(id)
    }

    private fun handleCancel(taskId: String?) {
        val targetId = taskId ?: activeProcessId ?: return
        cancelledIds.add(targetId)

        if (activeProcessId == targetId) {
            serviceScope.launch {
                runCatching { YoutubeDL.getInstance().destroyProcessById(targetId) }
            }
        } else {
            DownloadStateStore.updateItem(targetId) {
                if (it.status == DownloadStatus.QUEUED) {
                    it.copy(
                        status = DownloadStatus.CANCELLED,
                        statusDetail = "Отменено"
                    )
                } else {
                    it
                }
            }
        }
    }

    private fun handleEngineUpdate() {
        serviceScope.launch {
            DownloadStateStore.setEngineStatus("Обновление yt-dlp...")
            updateProgressNotification("Обновление движка yt-dlp...", 0, true, null)
            val result = runCatching { EngineInitializer.updateYtDlp(applicationContext) }
            result.onSuccess { status ->
                val ver = EngineInitializer.currentVersion(applicationContext)
                val suffix = ver?.let { " ($it)" }.orEmpty()
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "yt-dlp обновлён до версии$suffix"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp уже актуальной версии$suffix"
                    null -> "Обновление завершено$suffix"
                }
                DownloadStateStore.setEngineStatus(msg)
            }.onFailure { err ->
                DownloadStateStore.setEngineStatus("Ошибка обновления: ${err.localizedMessage}")
            }
            if (activeProcessId == null) {
                stopForegroundAndSelf()
            }
        }
    }

    @Synchronized
    private fun startWorkerIfNeeded() {
        if (workerStarted) return
        workerStarted = true
        serviceScope.launch {
            acquireWakeLock()
            try {
                for (taskId in queue) {
                    if (cancelledIds.contains(taskId)) {
                        DownloadStateStore.updateItem(taskId) {
                            it.copy(status = DownloadStatus.CANCELLED, statusDetail = "Отменено")
                        }
                        continue
                    }

                    val item = DownloadStateStore.getItem(taskId) ?: continue
                    processSingleDownload(item)

                    if (queue.isEmpty) {
                        break
                    }
                }
            } finally {
                releaseWakeLock()
                workerStarted = false
                if (queue.isEmpty) {
                    stopForegroundAndSelf()
                } else {
                    startWorkerIfNeeded()
                }
            }
        }
    }

    private suspend fun processSingleDownload(item: DownloadItem) {
        val stagingDir = File(getExternalFilesDir(null) ?: filesDir, "staging/${item.id}")
        stagingDir.mkdirs()
        activeProcessId = item.id

        try {
            DownloadStateStore.updateItem(item.id) {
                it.copy(
                    status = DownloadStatus.PREPARING,
                    progress = 0,
                    statusDetail = "Инициализация движка..."
                )
            }
            updateProgressNotification("Подготовка: ${item.format.label}", 0, true, item.id)

            EngineInitializer.ensureInitialized(applicationContext)
            runCatching {
                EngineInitializer.ensureUpToDateIfOutdated(applicationContext) { statusMsg ->
                    DownloadStateStore.updateItem(item.id) {
                        it.copy(statusDetail = statusMsg)
                    }
                    updateProgressNotification(statusMsg, 0, true, item.id)
                }
            }

            if (cancelledIds.contains(item.id)) {
                markCancelled(item.id)
                return
            }

            // Try to fetch clean video title for notification & UI; continue even if metadata fails.
            val videoTitle = runCatching {
                DownloadStateStore.updateItem(item.id) {
                    it.copy(statusDetail = "Получение информации о видео...")
                }
                YoutubeDL.getInstance().getInfo(item.url).title?.takeIf { it.isNotBlank() }
            }.getOrNull() ?: "Видео YouTube"

            DownloadStateStore.updateItem(item.id) {
                it.copy(
                    title = videoTitle,
                    status = DownloadStatus.DOWNLOADING,
                    statusDetail = "Скачивание ${item.format.label}..."
                )
            }
            updateProgressNotification(videoTitle, 0, true, item.id)

            val outputTemplate = File(stagingDir, "%(title).120B.%(ext)s").absolutePath
            val request = YoutubeDLRequest(item.url).apply {
                YtDlpOptionsBuilder.buildOptions(
                    format = item.format,
                    videoQuality = item.videoQuality,
                    audioQuality = item.audioQuality,
                    outputTemplatePath = outputTemplate
                ).forEach { (flag, value) ->
                    if (value != null) addOption(flag, value) else addOption(flag)
                }
            }

            YoutubeDL.getInstance().execute(request, item.id) { progress, etaInSeconds, line ->
                val clamped = progress.toInt().coerceIn(0, 100)
                val isProcessing = line.contains("[ExtractAudio]") ||
                    line.contains("[Merger]") ||
                    line.contains("[ffmpeg]")

                val nextStatus = if (isProcessing) {
                    DownloadStatus.PROCESSING
                } else {
                    DownloadStatus.DOWNLOADING
                }

                val detail = when {
                    isProcessing -> "Конвертация / сборка ${item.format.label}..."
                    clamped > 0 && etaInSeconds > 0 -> "$clamped% • осталось ${etaInSeconds}с"
                    clamped > 0 -> "$clamped%"
                    else -> "Загрузка потока..."
                }

                DownloadStateStore.updateItem(item.id) {
                    it.copy(
                        status = nextStatus,
                        progress = if (isProcessing) 100 else clamped,
                        etaSeconds = etaInSeconds,
                        statusDetail = detail
                    )
                }

                maybeUpdateProgressNotification(
                    title = videoTitle,
                    progress = if (isProcessing) 100 else clamped,
                    indeterminate = isProcessing || clamped <= 0,
                    taskId = item.id
                )
            }

            if (cancelledIds.contains(item.id)) {
                markCancelled(item.id)
                return
            }

            DownloadStateStore.updateItem(item.id) {
                it.copy(
                    status = DownloadStatus.PROCESSING,
                    progress = 100,
                    statusDetail = "Сохранение в Download/YTDownloader..."
                )
            }
            updateProgressNotification("Сохранение: $videoTitle", 100, true, item.id)

            val downloadedFile = findOutputFile(stagingDir, item.format.extension)
                ?: throw IllegalStateException("Итоговый ${item.format.label}-файл не найден")

            val saved = MediaStorageHelper.saveToPublicDownloads(
                context = applicationContext,
                sourceFile = downloadedFile,
                format = item.format
            )

            DownloadStateStore.updateItem(item.id) {
                it.copy(
                    title = videoTitle,
                    status = DownloadStatus.COMPLETED,
                    progress = 100,
                    etaSeconds = 0,
                    statusDetail = "Сохранено: ${saved.displayPath}",
                    savedUri = saved.uri,
                    savedLocationText = saved.displayPath
                )
            }

            postResultNotification(
                title = videoTitle,
                text = "Готово (${item.format.label}) • ${saved.displayPath}",
                fileUri = saved.uri,
                format = item.format
            )
        } catch (e: YoutubeDL.CanceledException) {
            markCancelled(item.id)
        } catch (t: Throwable) {
            if (cancelledIds.contains(item.id)) {
                markCancelled(item.id)
            } else {
                val msg = t.localizedMessage ?: "Неизвестная ошибка загрузки"
                DownloadStateStore.updateItem(item.id) {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        statusDetail = "Ошибка",
                        errorMessage = msg
                    )
                }
                postResultNotification(
                    title = "Ошибка скачивания",
                    text = msg,
                    fileUri = null,
                    format = item.format
                )
            }
        } finally {
            activeProcessId = null
            cancelledIds.remove(item.id)
            stagingDir.deleteRecursively()
        }
    }

    private fun markCancelled(taskId: String) {
        DownloadStateStore.updateItem(taskId) {
            it.copy(status = DownloadStatus.CANCELLED, statusDetail = "Отменено")
        }
    }

    private fun findOutputFile(dir: File, expectedExt: String): File? {
        val files = dir.listFiles()?.filter { it.isFile && it.length() > 0 } ?: return null
        return files.firstOrNull { it.extension.equals(expectedExt, ignoreCase = true) }
            ?: files.maxByOrNull { it.lastModified() }
    }

    private fun maybeUpdateProgressNotification(
        title: String,
        progress: Int,
        indeterminate: Boolean,
        taskId: String?
    ) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyMs < 450L && progress < 100) return
        lastNotifyMs = now
        updateProgressNotification(title, progress, indeterminate, taskId)
    }

    private fun updateProgressNotification(
        title: String,
        progress: Int,
        indeterminate: Boolean,
        taskId: String?
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            NOTIFICATION_PROGRESS_ID,
            buildProgressNotification(title, progress, indeterminate, taskId)
        )
    }

    private fun buildProgressNotification(
        title: String,
        progress: Int,
        indeterminate: Boolean,
        taskId: String?
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, YTDownloaderApp.CHANNEL_DOWNLOAD_PROGRESS)
            .setSmallIcon(R.drawable.ic_download_notification)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "Обработка..." else "Загрузка: $progress%")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .setProgress(100, progress, indeterminate)

        if (taskId != null) {
            val cancelIntent = Intent(this, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            val cancelPending = PendingIntent.getService(
                this,
                taskId.hashCode(),
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Отмена", cancelPending)
        }

        return builder.build()
    }

    private fun postResultNotification(
        title: String,
        text: String,
        fileUri: Uri?,
        format: MediaFormat
    ) {
        val manager = getSystemService(NotificationManager::class.java) ?: return

        val targetIntent = if (fileUri != null) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    fileUri,
                    if (format == MediaFormat.MP3) "audio/mpeg" else "video/mp4"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(this, MainActivity::class.java)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, YTDownloaderApp.CHANNEL_DOWNLOAD_RESULT)
            .setSmallIcon(R.drawable.ic_download_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify((System.currentTimeMillis() % 100000).toInt() + 100, notification)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YTDownloader:DownloadLock")
            .apply {
                setReferenceCounted(false)
                acquire(30 * 60 * 1000L) // max 30 min safety cap
            }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_PROGRESS_ID = 1001

        const val ACTION_ENQUEUE = "com.dagai.ytdownloader.action.ENQUEUE"
        const val ACTION_CANCEL = "com.dagai.ytdownloader.action.CANCEL"
        const val ACTION_UPDATE_ENGINE = "com.dagai.ytdownloader.action.UPDATE_ENGINE"

        const val EXTRA_URL = "extra_url"
        const val EXTRA_FORMAT = "extra_format"
        const val EXTRA_VIDEO_QUALITY = "extra_video_quality"
        const val EXTRA_AUDIO_QUALITY = "extra_audio_quality"
        const val EXTRA_TASK_ID = "extra_task_id"

        fun enqueue(
            context: Context,
            url: String,
            format: MediaFormat,
            videoQuality: VideoQuality,
            audioQuality: AudioQuality
        ) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FORMAT, format.name)
                putExtra(EXTRA_VIDEO_QUALITY, videoQuality.name)
                putExtra(EXTRA_AUDIO_QUALITY, audioQuality.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateEngine(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_UPDATE_ENGINE
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
