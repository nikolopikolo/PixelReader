package com.pixelreader.wear.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

class PdfPageManager(file: File) : Closeable {
    private val mutex = Mutex()
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private val aspectRatios = mutableMapOf<Int, Float>()

    // 24 MB LRU cache for fast page flipping & smooth scrolling
    private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val darkPaint by lazy {
        Paint().apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }

    var pageCount: Int = 0
        private set

    init {
        try {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd = descriptor
            val pdfRenderer = PdfRenderer(descriptor)
            renderer = pdfRenderer
            pageCount = pdfRenderer.pageCount
        } catch (_: Exception) {
            pageCount = 0
        }
    }

    fun getCachedPage(pageIndex: Int, targetWidthPx: Int, darkMode: Boolean): Bitmap? {
        val clampedWidth = targetWidthPx.coerceIn(200, 1200)
        val key = "$pageIndex:$clampedWidth:$darkMode"
        val bmp = bitmapCache.get(key)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    suspend fun getPageAspectRatio(pageIndex: Int): Float = withContext(Dispatchers.IO) {
        aspectRatios[pageIndex]?.let { return@withContext it }
        mutex.withLock {
            aspectRatios[pageIndex]?.let { return@withLock it }
            val r = renderer ?: return@withLock 0.707f
            if (pageIndex !in 0 until r.pageCount) return@withLock 0.707f
            try {
                r.openPage(pageIndex).use { page ->
                    val ratio = if (page.height > 0) page.width.toFloat() / page.height.toFloat() else 0.707f
                    aspectRatios[pageIndex] = ratio
                    ratio
                }
            } catch (_: Exception) {
                0.707f
            }
        }
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        darkMode: Boolean = false
    ): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidthPx.coerceIn(200, 1200)
        val cacheKey = "$pageIndex:$clampedWidth:$darkMode"
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        mutex.withLock {
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }
            val r = renderer ?: return@withLock null
            if (pageIndex !in 0 until r.pageCount) return@withLock null

            try {
                r.openPage(pageIndex).use { page ->
                    val ratio = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
                    aspectRatios[pageIndex] = 1f / ratio
                    val targetHeight = (clampedWidth * ratio).toInt().coerceIn(200, 1800)

                    // Render directly to ARGB_8888 without extra bitmap copy
                    val bitmap = Bitmap.createBitmap(clampedWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    if (darkMode) {
                        val inverted = Bitmap.createBitmap(clampedWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(inverted).drawBitmap(bitmap, 0f, 0f, darkPaint)
                        bitmap.recycle()
                        bitmapCache.put(cacheKey, inverted)
                        inverted
                    } else {
                        bitmapCache.put(cacheKey, bitmap)
                        bitmap
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun close() {
        try {
            bitmapCache.evictAll()
        } catch (_: Exception) {}
        try {
            renderer?.close()
        } catch (_: Exception) {}
        try {
            pfd?.close()
        } catch (_: Exception) {}
        renderer = null
        pfd = null
    }
}
