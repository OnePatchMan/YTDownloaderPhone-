package com.dagai.ytdownloader.service

import com.dagai.ytdownloader.model.DownloadItem
import com.dagai.ytdownloader.model.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory reactive store shared between [DownloadForegroundService] and the UI.
 */
object DownloadStateStore {
    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val _engineStatus = MutableStateFlow<String?>(null)
    val engineStatus: StateFlow<String?> = _engineStatus.asStateFlow()

    fun addOrPrepend(item: DownloadItem) {
        _items.update { current -> listOf(item) + current }
    }

    fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.update { current ->
            current.map { item -> if (item.id == id) transform(item) else item }
        }
    }

    fun getItem(id: String): DownloadItem? = _items.value.firstOrNull { it.id == id }

    fun clearFinished() {
        _items.update { current ->
            current.filter {
                it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.PREPARING ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PROCESSING
            }
        }
    }

    fun setEngineStatus(message: String?) {
        _engineStatus.value = message
    }
}
