package com.tas.autobuyer.service

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        const val ACTION_START = "action_start"
        const val ACTION_STOP = "action_stop"

        @Volatile
        private var instance: ScreenCaptureService? = null

        private val _isReady = MutableStateFlow(false)
        val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

        fun captureLatestFrame(): Bitmap? = instance?.copyLatestBitmap()
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private val lock = Any()
    private var latestBitmap: Bitmap? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            releaseResources()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        captureThread = HandlerThread("TasScreenCapture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            releaseResources()
            stopSelf()
            return START_NOT_STICKY
        }

        // Android 14+ wajib memanggil startForeground SEBELUM getMediaProjection
        val notification = NotificationHelper.buildForegroundNotification(
            this, "Tangkapan layar aktif untuk deteksi visual"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.ID_SERVICE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NotificationHelper.ID_SERVICE, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            setupProjection(resultCode, data)
        }
        return START_NOT_STICKY
    }

    private fun getScreenSpec(): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            val dpi = resources.configuration.densityDpi
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
        }
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        releaseResources()
        val mgr = getSystemService(MediaProjectionManager::class.java)
        val projection = mgr.getMediaProjection(resultCode, data) ?: return
        projection.registerCallback(projectionCallback, captureHandler)
        mediaProjection = projection

        val (width, height, dpi) = getScreenSpec()
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * img.width

                val temp = Bitmap.createBitmap(
                    img.width + rowPadding / pixelStride,
                    img.height,
                    Bitmap.Config.ARGB_8888
                )
                temp.copyPixelsFromBuffer(buffer)
                val clean = Bitmap.createBitmap(temp, 0, 0, img.width, img.height)
                if (temp !== clean) temp.recycle()

                synchronized(lock) {
                    latestBitmap?.recycle()
                    latestBitmap = clean
                }
                _isReady.value = true
            } catch (_: Exception) {
                // Frame dilewati bila terjadi perubahan orientasi sementara
            } finally {
                img.close()
            }
        }, captureHandler)

        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "TASAutoBuyerDisplay",
            width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null, captureHandler
        )
    }

    private fun copyLatestBitmap(): Bitmap? {
        synchronized(lock) {
            val src = latestBitmap ?: return null
            if (src.isRecycled) return null
            return src.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    private fun releaseResources() {
        _isReady.value = false
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        synchronized(lock) {
            latestBitmap?.recycle()
            latestBitmap = null
        }
    }

    override fun onDestroy() {
        releaseResources()
        captureThread?.quitSafely()
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
