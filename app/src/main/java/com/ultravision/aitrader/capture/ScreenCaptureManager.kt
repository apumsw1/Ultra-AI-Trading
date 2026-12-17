package com.ultravision.aitrader.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

data class CapturedFrame(
    val bitmap: Bitmap,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int
)

class ScreenCaptureManager(
    private val context: Context,
    private val onProjectionRevoked: () -> Unit
) {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var callbackHandler: Handler? = null

    private val isReleased = AtomicBoolean(false)
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var screenDensityDpi: Int = DisplayMetrics.DENSITY_DEFAULT

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            release()
            onProjectionRevoked()
        }
    }

    @Synchronized
    fun startSession(resultCode: Int, resultData: Intent): Boolean {
        release()
        isReleased.set(false)

        val projectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, resultData)
            ?: return false

        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        screenDensityDpi = metrics.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_DEFAULT)
        val rawWidth = metrics.widthPixels.coerceAtLeast(720)
        val rawHeight = metrics.heightPixels.coerceAtLeast(1280)

        // Downscale high-resolution displays to keep memory and bandwidth bounded
        val scale = if (rawWidth > MAX_CAPTURE_WIDTH) {
            MAX_CAPTURE_WIDTH.toFloat() / rawWidth.toFloat()
        } else {
            1f
        }
        captureWidth = (rawWidth * scale).toInt().coerceAtLeast(480)
        captureHeight = (rawHeight * scale).toInt().coerceAtLeast(640)

        val thread = HandlerThread("UltraCaptureThread").apply { start() }
        val handler = Handler(thread.looper)
        handlerThread = thread
        callbackHandler = handler

        projection.registerCallback(projectionCallback, handler)

        val reader = ImageReader.newInstance(
            captureWidth,
            captureHeight,
            PixelFormat.RGBA_8888,
            2
        )

        val display = projection.createVirtualDisplay(
            "UltraAITraderVirtualDisplay",
            captureWidth,
            captureHeight,
            screenDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
        return true
    }

    fun isActive(): Boolean = !isReleased.get() && mediaProjection != null && imageReader != null

    suspend fun captureCompressedFrame(maxJpegBytes: Int = MAX_JPEG_BYTES): CapturedFrame? =
        withContext(Dispatchers.Default) {
            if (!isActive()) return@withContext null

            val reader = synchronized(this@ScreenCaptureManager) { imageReader } ?: return@withContext null
            var image: Image? = null
            var rawBitmap: Bitmap? = null
            var unpaddedBitmap: Bitmap? = null
            var chartBitmap: Bitmap? = null

            try {
                image = reader.acquireLatestImage() ?: return@withContext null
                val planes = image.planes
                if (planes.isEmpty()) return@withContext null

                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * captureWidth
                val paddedWidth = captureWidth + rowPadding / pixelStride

                val sourceBitmap = Bitmap.createBitmap(paddedWidth, captureHeight, Bitmap.Config.ARGB_8888)
                rawBitmap = sourceBitmap
                sourceBitmap.copyPixelsFromBuffer(buffer)

                val fullBitmap = if (paddedWidth != captureWidth) {
                    Bitmap.createBitmap(sourceBitmap, 0, 0, captureWidth, captureHeight).also {
                        sourceBitmap.recycle()
                        rawBitmap = null
                    }
                } else {
                    rawBitmap = null
                    sourceBitmap
                }
                unpaddedBitmap = fullBitmap

                val cropped = cropAndResizeChartRegion(fullBitmap)
                if (cropped !== fullBitmap) {
                    fullBitmap.recycle()
                }
                unpaddedBitmap = null
                chartBitmap = cropped

                val jpegBytes = compressToLimit(cropped, maxJpegBytes)
                chartBitmap = null
                CapturedFrame(
                    bitmap = cropped,
                    jpegBytes = jpegBytes,
                    width = cropped.width,
                    height = cropped.height
                )
            } catch (_: Exception) {
                rawBitmap?.recycle()
                unpaddedBitmap?.recycle()
                chartBitmap?.recycle()
                null
            } finally {
                image?.close()
            }
        }

    /**
     * Crops away system status bar, top chrome, and bottom navigation/order buttons while keeping
     * the full candlestick region and right-side price axis intact and readable.
     */
    private fun cropAndResizeChartRegion(source: Bitmap): Bitmap {
        val srcW = source.width
        val srcH = source.height
        if (srcW < 320 || srcH < 320) return source

        val cropLeft = (srcW * 0.01f).toInt().coerceAtLeast(0)
        val cropTop = (srcH * 0.07f).toInt().coerceAtLeast(0)
        val cropRight = (srcW * 0.99f).toInt().coerceAtMost(srcW)
        val cropBottom = (srcH * 0.86f).toInt().coerceAtMost(srcH)

        val cropW = (cropRight - cropLeft).coerceAtLeast(srcW / 2)
        val cropH = (cropBottom - cropTop).coerceAtLeast(srcH / 2)

        val roiBitmap = Bitmap.createBitmap(source, cropLeft, cropTop, cropW, cropH)
        if (roiBitmap.width <= MAX_UPLOAD_WIDTH && roiBitmap.height <= MAX_UPLOAD_HEIGHT) {
            return roiBitmap
        }

        val widthRatio = MAX_UPLOAD_WIDTH.toFloat() / roiBitmap.width.toFloat()
        val heightRatio = MAX_UPLOAD_HEIGHT.toFloat() / roiBitmap.height.toFloat()
        val scale = minOf(widthRatio, heightRatio, 1f)
        val targetW = (roiBitmap.width * scale).toInt().coerceAtLeast(360)
        val targetH = (roiBitmap.height * scale).toInt().coerceAtLeast(360)

        return Bitmap.createScaledBitmap(roiBitmap, targetW, targetH, true).also {
            roiBitmap.recycle()
        }
    }

    private fun compressToLimit(bitmap: Bitmap, maxBytes: Int): ByteArray {
        val stream = ByteArrayOutputStream()
        var quality = 80
        while (quality >= 52) {
            stream.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            if (stream.size() <= maxBytes) {
                break
            }
            quality -= 7
        }
        return stream.toByteArray()
    }

    @Synchronized
    fun release() {
        if (isReleased.getAndSet(true) && mediaProjection == null && virtualDisplay == null && imageReader == null) {
            return
        }
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.stop() }
        runCatching { handlerThread?.quitSafely() }

        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        callbackHandler = null
        handlerThread = null
    }

    companion object {
        private const val MAX_CAPTURE_WIDTH = 1080
        private const val MAX_UPLOAD_WIDTH = 960
        private const val MAX_UPLOAD_HEIGHT = 1280
        const val MAX_JPEG_BYTES = 340 * 1024
    }
}
