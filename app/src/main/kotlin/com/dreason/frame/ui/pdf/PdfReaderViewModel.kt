package com.dreason.frame.ui.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class PdfReaderUiState(
    val fileName: String? = null,
    val pageSizes: List<PageSize> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    /** Increments every time a new document is opened, so the UI can reset scroll/zoom. */
    val documentVersion: Int = 0,
) {
    val pageCount: Int get() = pageSizes.size
    val hasDocument: Boolean get() = pageSizes.isNotEmpty()
}

@HiltViewModel
class PdfReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PdfReaderUiState())
    val uiState: StateFlow<PdfReaderUiState> = _uiState.asStateFlow()

    private var document: PdfDocument? = null
    private var openJob: Job? = null

    // Cache rendered pages, keyed by "page:width". Sized to 1/8 of the app heap.
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun open(uri: Uri) {
        openJob?.cancel()
        _uiState.update { it.copy(isLoading = true, error = null) }
        openJob = viewModelScope.launch {
            try {
                val newDoc = PdfDocument.open(context, uri)
                closeDocument()
                document = newDoc
                _uiState.update {
                    PdfReaderUiState(
                        fileName = queryDisplayName(uri),
                        pageSizes = newDoc.pageSizes,
                        documentVersion = it.documentVersion + 1,
                    )
                }
            } catch (e: SecurityException) {
                fail("沒有權限讀取此檔案")
            } catch (e: IOException) {
                fail("無法開啟 PDF（檔案可能損毀或已加密）")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail("開啟失敗：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Returns a cached bitmap synchronously if present. */
    fun cachedPage(index: Int, width: Int): Bitmap? = cache.get(key(index, width))

    suspend fun renderPage(index: Int, width: Int): Bitmap? {
        cache.get(key(index, width))?.let { return it }
        val doc = document ?: return null
        val bitmap = doc.renderPage(index, width) ?: return null
        // A different document may have been opened while we were rendering.
        if (document !== doc) return null
        cache.put(key(index, width), bitmap)
        return bitmap
    }

    fun dismissError() = _uiState.update { it.copy(error = null) }

    private fun fail(message: String) =
        _uiState.update { it.copy(isLoading = false, error = message) }

    private fun key(index: Int, width: Int) = "$index:$width"

    private fun closeDocument() {
        document?.close()
        document = null
        cache.evictAll()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment

    override fun onCleared() {
        closeDocument()
    }
}
