package com.clipforge.feature.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import com.clipforge.core.data.StoragePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface LibraryMessage {
    data class Saved(val where: String) : LibraryMessage
    data class Failed(val reason: String) : LibraryMessage
    data object Deleted : LibraryMessage
    data class NeedsStoragePermission(val item: LibraryItem) : LibraryMessage
}

data class LibraryStorage(val freeBytes: Long = 0L, val totalAppBytes: Long = 0L, val fileCount: Int = 0)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val all = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val _query = MutableStateFlow("")
    private val _filter = MutableStateFlow(LibraryFilter.ALL)
    private val _loading = MutableStateFlow(true)
    private val _message = MutableStateFlow<LibraryMessage?>(null)
    private val _storage = MutableStateFlow(LibraryStorage())
    val storage: StateFlow<LibraryStorage> = _storage.asStateFlow()
    private var refreshJob: Job? = null

    val query: StateFlow<String> = _query.asStateFlow()
    val filter: StateFlow<LibraryFilter> = _filter.asStateFlow()
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    val message: StateFlow<LibraryMessage?> = _message.asStateFlow()
    val items: StateFlow<List<LibraryItem>> = combine(all, _query, _filter) { a, q, f -> filterItems(a, q, f) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(q: String) { _query.value = q }
    fun setFilter(f: LibraryFilter) { _filter.value = f }
    fun consumeMessage() { _message.value = null }
    fun fail(reason: String) { _message.value = LibraryMessage.Failed(reason) }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                fun scan(dir: File, kind: LibraryKind) = dir.listFiles { f -> f.isFile && f.extension.lowercase() in LibraryItem.ALL_EXT }
                    ?.map { LibraryItem(it, kind) }.orEmpty()
                val list = scan(AppGraph.recordingsDir, LibraryKind.RECORDING) + scan(AppGraph.exportsDir, LibraryKind.EXPORT) + scan(AppGraph.designsDir, LibraryKind.DESIGN)
                Triple(list, StoragePolicy.freeBytes(AppGraph.recordingsDir), list.sumOf { it.sizeBytes })
            }
            all.value = result.first
            _storage.value = LibraryStorage(result.second, result.third, result.first.size)
            _loading.value = false
        }
    }

    fun delete(item: LibraryItem) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                File(item.file.path + ".markers.json").delete()
                item.file.delete()
            }
            if (ok) {
                all.update { list -> list.filterNot { it.file == item.file } }
                _storage.update { it.copy(totalAppBytes = (it.totalAppBytes - item.sizeBytes).coerceAtLeast(0L), fileCount = (it.fileCount - 1).coerceAtLeast(0)) }
                _message.value = LibraryMessage.Deleted
            } else _message.value = LibraryMessage.Failed("delete")
        }
    }

    fun saveToGallery(item: LibraryItem) {
        viewModelScope.launch {
            _message.value = when (val r = GalleryExporter.copy(getApplication(), item.file)) {
                is GalleryResult.Success -> LibraryMessage.Saved(r.location)
                GalleryResult.NeedsLegacyPermission -> LibraryMessage.NeedsStoragePermission(item)
                is GalleryResult.Failure -> LibraryMessage.Failed(r.message)
            }
        }
    }
}
