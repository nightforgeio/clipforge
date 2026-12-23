package com.clipforge.feature.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface LibraryMessage {
    data class Saved(val where: String) : LibraryMessage
    data class Failed(val reason: String) : LibraryMessage
    data object Deleted : LibraryMessage
    data object NeedsStoragePermission : LibraryMessage
}

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val all = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val _query = MutableStateFlow("")
    private val _filter = MutableStateFlow(LibraryFilter.ALL)
    private val _loading = MutableStateFlow(true)
    private val _message = MutableStateFlow<LibraryMessage?>(null)

    val query: StateFlow<String> = _query.asStateFlow()
    val filter: StateFlow<LibraryFilter> = _filter.asStateFlow()
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    val message: StateFlow<LibraryMessage?> = _message.asStateFlow()
    val items: StateFlow<List<LibraryItem>> = combine(all, _query, _filter) { a, q, f -> filterItems(a, q, f) }
        .let { flow ->
            val state = MutableStateFlow<List<LibraryItem>>(emptyList())
            viewModelScope.launch(Dispatchers.Default) { flow.collect { state.value = it } }
            state.asStateFlow()
        }

    fun setQuery(q: String) { _query.value = q }
    fun setFilter(f: LibraryFilter) { _filter.value = f }
    fun consumeMessage() { _message.value = null }
    fun fail(reason: String) { _message.value = LibraryMessage.Failed(reason) }

    fun refresh() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                fun scan(dir: File, kind: LibraryKind) = dir.listFiles { f -> f.isFile && f.extension.lowercase() in LibraryItem.ALL_EXT }
                    ?.map { LibraryItem(it, kind) }.orEmpty()
                scan(AppGraph.recordingsDir, LibraryKind.RECORDING) + scan(AppGraph.exportsDir, LibraryKind.EXPORT) + scan(AppGraph.designsDir, LibraryKind.DESIGN)
            }
            all.value = list
            _loading.value = false
        }
    }

    fun delete(item: LibraryItem) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                // Remove sidecar files (e.g. highlight markers) with the video.
                File(item.file.path + ".markers.json").delete()
                item.file.delete()
            }
            _message.value = if (ok) LibraryMessage.Deleted else LibraryMessage.Failed("delete")
            all.update { list -> list.filterNot { it.file == item.file } }
        }
    }

    fun saveToGallery(item: LibraryItem) {
        viewModelScope.launch {
            _message.value = when (val r = GalleryExporter.copy(getApplication(), item.file)) {
                is GalleryResult.Success -> LibraryMessage.Saved(r.location)
                GalleryResult.NeedsLegacyPermission -> LibraryMessage.NeedsStoragePermission
                is GalleryResult.Failure -> LibraryMessage.Failed(r.message)
            }
        }
    }
}
