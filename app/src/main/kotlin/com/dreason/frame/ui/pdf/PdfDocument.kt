package com.dreason.frame.ui.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

/** Size of a PDF page in points (1/72 inch). */
data class PageSize(val width: Int, val height: Int) {
    val aspectRatio: Float get() = if (width <= 0 || height <= 0) 1f else width.toFloat() / height
}

/**
 * Thin wrapper around [PdfRenderer].
 *
 * PdfRenderer allows only one page open at a time and is not thread-safe,
 * so every access goes through [mutex].
 */
class PdfDocument private constructor(
    private val fd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val pageSizes: List<PageSize>,
) : Closeable {

    private val mutex = Mutex()
    private var closed = false

    val pageCount: Int get() = pageSizes.size

    /** Renders [index] to a bitmap [targetWidth] pixels wide, or null if closed. */
    suspend fun renderPage(index: Int, targetWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || index !in pageSizes.indices || targetWidth <= 0) return@withLock null
            val size = pageSizes[index]
            val width = targetWidth.coerceAtMost(MAX_BITMAP_SIDE)
            val height = (width / size.aspectRatio).toInt().coerceIn(1, MAX_BITMAP_SIDE)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE) // PDF pages are transparent by default
            renderer.openPage(index).use { page ->
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            bitmap
        }
    }

    override fun close() {
        // Called from the main thread on ViewModel clear; wait for an in-flight render.
        runBlocking {
            mutex.withLock {
                if (closed) return@withLock
                closed = true
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }

    companion object {
        private const val MAX_BITMAP_SIDE = 4096

        suspend fun open(context: Context, uri: Uri): PdfDocument = withContext(Dispatchers.IO) {
            val fd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: error("無法開啟檔案")
            try {
                val renderer = PdfRenderer(fd)
                val sizes = (0 until renderer.pageCount).map { i ->
                    renderer.openPage(i).use { PageSize(it.width, it.height) }
                }
                PdfDocument(fd, renderer, sizes)
            } catch (t: Throwable) {
                fd.close()
                throw t
            }
        }
    }
}
