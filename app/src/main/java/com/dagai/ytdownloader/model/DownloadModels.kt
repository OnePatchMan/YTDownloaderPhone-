package com.dagai.ytdownloader.model

import android.net.Uri
import java.net.URI
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class MediaFormat(val label: String, val extension: String) {
    MP3("MP3", "mp3"),
    MP4("MP4", "mp4")
}

enum class VideoQuality(val label: String, val maxHeight: Int?) {
    BEST("Максимум", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480),
    P360("360p", 360)
}

enum class AudioQuality(val label: String, val bitrateKbps: Int?) {
    BEST("Лучшее", null),
    K320("320 kbps", 320),
    K192("192 kbps", 192),
    K128("128 kbps", 128)
}

enum class DownloadStatus {
    QUEUED,
    PREPARING,
    DOWNLOADING,
    PROCESSING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class DownloadItem(
    val id: String,
    val url: String,
    val title: String,
    val format: MediaFormat,
    val qualityLabel: String,
    val videoQuality: VideoQuality,
    val audioQuality: AudioQuality,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Int = 0,
    val etaSeconds: Long = -1L,
    val statusDetail: String = "В очереди...",
    val savedUri: Uri? = null,
    val savedLocationText: String? = null,
    val errorMessage: String? = null
)

object YouTubeUrlParser {
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /**
     * Extracts and validates the first YouTube URL from raw input or Android share text.
     */
    fun extractValidYouTubeUrl(rawInput: String): String? {
        val candidate = URL_REGEX.find(rawInput.trim())?.value
            ?.trimEnd('.', ',', ';', ')', ']', '!')
            ?: return null

        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null

        val host = uri.host?.lowercase() ?: return null
        return if (isYouTubeHost(host)) candidate else null
    }

    fun isYouTubeHost(host: String): Boolean {
        val normalized = host.lowercase()
        return normalized == "youtu.be" ||
            normalized == "youtube.com" ||
            normalized == "youtube-nocookie.com" ||
            normalized.endsWith(".youtube.com") ||
            normalized.endsWith(".youtube-nocookie.com")
    }
}

object YtDlpOptionsBuilder {
    /**
     * Produces deterministic `yt-dlp` CLI option pairs for MP3 or MP4 downloads.
     */
    fun buildOptions(
        format: MediaFormat,
        videoQuality: VideoQuality,
        audioQuality: AudioQuality,
        outputTemplatePath: String
    ): List<Pair<String, String?>> {
        val options = mutableListOf<Pair<String, String?>>(
            "--no-playlist" to null,
            "--newline" to null,
            "--restrict-filenames" to null,
            "-o" to outputTemplatePath
        )

        when (format) {
            MediaFormat.MP4 -> {
                val selector = when (val h = videoQuality.maxHeight) {
                    null -> "bv*[vcodec^=avc]+ba[acodec^=mp4a]/bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b"
                    else -> "bv*[height<=$h][vcodec^=avc]+ba[acodec^=mp4a]/bv*[height<=$h][ext=mp4]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b"
                }
                options += "-f" to selector
                options += "--merge-output-format" to "mp4"
            }

            MediaFormat.MP3 -> {
                val qualityArg = audioQuality.bitrateKbps?.let { "${it}K" } ?: "0"
                options += "-x" to null
                options += "--audio-format" to "mp3"
                options += "--audio-quality" to qualityArg
                options += "--embed-metadata" to null
            }
        }

        return options
    }
}

object YtDlpVersionUtils {
    private val DATE_PREFIX_REGEX = Regex("""^(\d{4})\.(\d{2})\.(\d{2})""")

    /**
     * Returns true when [version] (e.g. `2025.11.12`) is missing, unparseable,
     * or older than [maxAgeDays] relative to [today].
     */
    fun isVersionOutdated(
        version: String?,
        today: LocalDate = LocalDate.now(),
        maxAgeDays: Long = 30
    ): Boolean {
        if (version.isNullOrBlank()) return true
        val match = DATE_PREFIX_REGEX.find(version.trim()) ?: return true
        val year = match.groupValues[1].toIntOrNull() ?: return true
        val month = match.groupValues[2].toIntOrNull() ?: return true
        val day = match.groupValues[3].toIntOrNull() ?: return true

        val releaseDate = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return true
        return ChronoUnit.DAYS.between(releaseDate, today) > maxAgeDays
    }
}
