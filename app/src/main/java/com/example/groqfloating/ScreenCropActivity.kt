package com.example.groqfloating

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

class ScreenCropActivity : Activity() {

    companion object {
        private const val REQUEST_MEDIA_PROJECTION = 1001
        const val EXTRA_CROPPED_PATH = "extra_cropped_path"
    }

    private lateinit var projectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var fullScreenBitmap: Bitmap? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val intent = projectionManager.createScreenCaptureIntent()
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_MEDIA_PROJECTION)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memulai tangkap layar: ${e.message}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                captureScreenOnce(resultCode, data)
            } else {
                Toast.makeText(this, "Izin tangkap layar dibatalkan", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun getScreenDimensions(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), density)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.densityDpi)
        }
    }

    private fun captureScreenOnce(resultCode: Int, data: Intent) {
        val (width, height, density) = getScreenDimensions()

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        mediaProjection = projectionManager.getMediaProjection(resultCode, data)

        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                cleanupProjection()
            }
        }, mainHandler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "GroqScreenCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )

        mainHandler.postDelayed({
            try {
                val image = imageReader?.acquireLatestImage()
                if (image != null) {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)

                    val rawBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride.coerceAtLeast(1),
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    rawBitmap.copyPixelsFromBuffer(buffer)
                    image.close()

                    fullScreenBitmap = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                    if (rawBitmap != fullScreenBitmap) {
                        rawBitmap.recycle()
                    }
                    cleanupProjection()
                    showCropOverlay()
                } else {
                    cleanupProjection()
                    Toast.makeText(this, "Gagal mengambil tangkapan layar", Toast.LENGTH_SHORT).show()
                    finish()
                }
            } catch (e: Exception) {
                cleanupProjection()
                Toast.makeText(this, "Error capture: ${e.message}", Toast.LENGTH_SHORT).show()
                finish()
            }
        }, 350)
    }

    private fun showCropOverlay() {
        val bmp = fullScreenBitmap ?: run {
            finish()
            return
        }
        setContentView(CropCanvasView(this, bmp) { cropped ->
            saveAndSendToService(cropped)
        })
    }

    private fun saveAndSendToService(cropped: Bitmap) {
        try {
            val outFile = File(cacheDir, "cropped_question.jpg")
            val scaled = scaleDownIfNeeded(cropped, 1024)
            FileOutputStream(outFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
            }
            if (scaled != cropped) {
                scaled.recycle()
            }

            val serviceIntent = Intent(this, FloatingBubbleService::class.java).apply {
                action = FloatingBubbleService.ACTION_ANALYZE_IMAGE
                putExtra(EXTRA_CROPPED_PATH, outFile.absolutePath)
            }
            startService(serviceIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memproses hasil crop: ${e.message}", Toast.LENGTH_LONG).show()
        } finally {
            fullScreenBitmap?.recycle()
            fullScreenBitmap = null
            if (!cropped.isRecycled) {
                cropped.recycle()
            }
            finish()
        }
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDim && h <= maxDim) return source
        val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
        return Bitmap.createScaledBitmap(
            source,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun cleanupProjection() {
        try {
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            mediaProjection?.stop()
            mediaProjection = null
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        cleanupProjection()
        fullScreenBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        super.onDestroy()
    }

    private class CropCanvasView(
        context: Context,
        private val screenBitmap: Bitmap,
        private val onCropDone: (Bitmap) -> Unit
    ) : View(context) {

        private val dimPaint = Paint().apply {
            color = Color.parseColor("#88000000")
        }
        private val boxPaint = Paint().apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val guidePaint = Paint().apply {
            color = Color.WHITE
            textSize = 40f
            isAntiAlias = true
        }

        private var startX = 0f
        private var startY = 0f
        private var currentX = 0f
        private var currentY = 0f
        private var dragging = false

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawBitmap(screenBitmap, 0f, 0f, null)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawText(
                "Geser jari untuk crop bagian soal lalu lepas",
                48f,
                110f,
                guidePaint
            )

            if (dragging) {
                val rect = normalizedRect()
                canvas.save()
                canvas.clipRect(rect)
                canvas.drawBitmap(screenBitmap, 0f, 0f, null)
                canvas.restore()
                canvas.drawRect(rect, boxPaint)
            }
        }

        private fun normalizedRect(): RectF {
            val maxW = screenBitmap.width.toFloat().coerceAtLeast(1f)
            val maxH = screenBitmap.height.toFloat().coerceAtLeast(1f)
            val left = minOf(startX, currentX).coerceIn(0f, maxW)
            val top = minOf(startY, currentY).coerceIn(0f, maxH)
            val right = maxOf(startX, currentX).coerceIn(0f, maxW)
            val bottom = maxOf(startY, currentY).coerceIn(0f, maxH)
            return RectF(left, top, right, bottom)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    currentX = event.x
                    currentY = event.y
                    dragging = true
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    currentX = event.x
                    currentY = event.y
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    currentX = event.x
                    currentY = event.y
                    val rect = normalizedRect()
                    val x = rect.left.toInt().coerceAtLeast(0)
                    val y = rect.top.toInt().coerceAtLeast(0)
                    val w = rect.width().toInt().coerceAtMost(screenBitmap.width - x)
                    val h = rect.height().toInt().coerceAtMost(screenBitmap.height - y)
                    if (w > 40 && h > 40) {
                        val cropped = Bitmap.createBitmap(screenBitmap, x, y, w, h)
                        onCropDone(cropped)
                    } else {
                        dragging = false
                        invalidate()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
