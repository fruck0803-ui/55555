package com.linesudoku.autosolver

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.delay

/**
 * Holds the MediaProjection session and captures fresh screen Bitmaps on demand.
 * Compliant with Android 14+ (registers MediaProjection.Callback before creating VirtualDisplay)
 * and uses full physical display bounds so tap coordinates align 1:1 with AccessibilityService.
 */
object ScreenCaptureManager {

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var screenWidth = 0
    private var screenHeight = 0

    var clickDelayMs: Long = 120L
    var numberFirstMode: Boolean = false

    fun start(context: Context, resultCode: Int, data: Intent) {
        stop()
        val manager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val density = context.resources.displayMetrics.densityDpi
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val projection = manager.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        // Required on Android 14 (API 34)+ before calling createVirtualDisplay
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, mainHandler)

        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection.createVirtualDisplay(
            "LineSudokuCapture",
            screenWidth,
            screenHeight,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
    }

    suspend fun captureBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        for (attempt in 0 until 10) {
            val image = reader.acquireLatestImage()
            if (image != null) {
                return try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * screenWidth

                    val raw = Bitmap.createBitmap(
                        screenWidth + rowPadding / pixelStride,
                        screenHeight,
                        Bitmap.Config.ARGB_8888
                    )
                    raw.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(raw, 0, 0, screenWidth, screenHeight)
                    raw.recycle()
                    cropped
                } finally {
                    image.close()
                }
            }
            delay(50)
        }
        return null
    }

    fun isReady(): Boolean = mediaProjection != null && imageReader != null

    fun stop() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        val projection = mediaProjection
        val callback = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (projection != null) {
            if (callback != null) {
                try {
                    projection.unregisterCallback(callback)
                } catch (_: Exception) {
                }
            }
            try {
                projection.stop()
            } catch (_: Exception) {
            }
        }
    }
}
