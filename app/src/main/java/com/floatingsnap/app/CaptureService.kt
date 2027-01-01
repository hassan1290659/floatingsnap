package com.floatingsnap.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaptureService : Service() {

    companion object {
        const val CHANNEL_ID = "capture_channel"
        const val NOTIF_ID = 202

        const val ACTION_TAKE_SCREENSHOT = "com.floatingsnap.app.TAKE_SCREENSHOT"
        const val ACTION_START_RECORD = "com.floatingsnap.app.START_RECORD"
        const val ACTION_STOP_RECORD = "com.floatingsnap.app.STOP_RECORD"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var videoUri: Uri? = null

    private var handlerThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        handlerThread = HandlerThread("CaptureThread").apply { start() }
        bgHandler = Handler(handlerThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TAKE_SCREENSHOT -> {
                startCaptureForeground("جاري التقاط الشاشة...")
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = getParcelableIntent(intent, EXTRA_RESULT_DATA)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    takeScreenshot(resultCode, data)
                } else {
                    stopSelf()
                }
            }
            ACTION_START_RECORD -> {
                startCaptureForeground("جاري تسجيل الشاشة...")
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = getParcelableIntent(intent, EXTRA_RESULT_DATA)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startRecording(resultCode, data)
                } else {
                    stopSelf()
                }
            }
            ACTION_STOP_RECORD -> {
                stopRecordingAndFinish()
            }
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun getParcelableIntent(intent: Intent, key: String): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Intent::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    private fun startCaptureForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun getScreenSpecs(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi = resources.configuration.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private fun takeScreenshot(resultCode: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)
        if (projection == null) {
            showToast("تعذّر بدء التقاط الشاشة")
            restoreBall()
            stopSelf()
            return
        }
        mediaProjection = projection

        val (width, height, dpi) = getScreenSpecs()
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                releaseAll()
            }
        }, bgHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "FloatingSnapShot",
            width,
            height,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            bgHandler
        )

        // Give the virtual display a short moment to render a frame
        bgHandler?.postDelayed({
            try {
                val image = reader.acquireLatestImage()
                if (image != null) {
                    val planes = image.planes
                    val buffer = planes[0].buffer
                    val pixelStride = planes[0].pixelStride
                    val rowStride = planes[0].rowStride
                    val rowPadding = rowStride - pixelStride * width

                    val fullBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    fullBitmap.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, width, height)
                    image.close()

                    val savedUri = saveBitmapToGallery(cropped)
                    fullBitmap.recycle()
                    cropped.recycle()

                    if (savedUri != null) {
                        mainHandler.post {
                            sendBroadcast(Intent(FloatingService.ACTION_SHOW_PREVIEW).apply {
                                setPackage(packageName)
                                putExtra(FloatingService.EXTRA_IMAGE_URI, savedUri.toString())
                            })
                        }
                    } else {
                        showToast("فشل حفظ الصورة")
                        restoreBall()
                    }
                } else {
                    showToast("لم يتم التقاط صورة، جرّب تاني")
                    restoreBall()
                }
            } catch (e: Exception) {
                showToast("حصل خطأ: ${e.message}")
                restoreBall()
            } finally {
                releaseAll()
                stopSelf()
            }
        }, 550)
    }

    private fun saveBitmapToGallery(bitmap: Bitmap): Uri? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Snap_$timestamp.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FloatingSnap")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            contentResolver.delete(uri, null, null)
            null
        }
    }

    private fun startRecording(resultCode: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)
        if (projection == null) {
            showToast("تعذّر بدء التسجيل")
            stopSelf()
            return
        }
        mediaProjection = projection

        val (rawWidth, rawHeight, dpi) = getScreenSpecs()
        // Ensure even dimensions for H.264 encoder compatibility
        val width = rawWidth - (rawWidth % 2)
        val height = rawHeight - (rawHeight % 2)

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Rec_$timestamp.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/FloatingSnap")
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            showToast("تعذّر إنشاء ملف الفيديو")
            releaseAll()
            stopSelf()
            return
        }
        videoUri = uri

        try {
            val pfd = contentResolver.openFileDescriptor(uri, "w") ?: throw IllegalStateException("No FD")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            val recordAudio = AppPrefs.isRecordAudioEnabled(this)

            recorder.apply {
                if (recordAudio) setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(pfd.fileDescriptor)
                setVideoSize(width, height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (recordAudio) setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setVideoEncodingBitRate(6_000_000)
                setVideoFrameRate(30)
                prepare()
            }
            mediaRecorder = recorder

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopRecordingAndFinish()
                }
            }, mainHandler)

            virtualDisplay = projection.createVirtualDisplay(
                "FloatingSnapRecord",
                width,
                height,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                null
            )

            recorder.start()
            broadcastRecording(true)
            showToast("بدأ تسجيل الشاشة — اضغط على الكورة الحمراء للإيقاف")
        } catch (e: Exception) {
            showToast("فشل بدء التسجيل: ${e.message}")
            broadcastRecording(false)
            releaseAll()
            stopSelf()
        }
    }

    private fun stopRecordingAndFinish() {
        try {
            mediaRecorder?.stop()
            showToast("تم حفظ الفيديو في المعرض (Movies/FloatingSnap)")
        } catch (_: Exception) {
            videoUri?.let {
                try { contentResolver.delete(it, null, null) } catch (_: Exception) {}
            }
        }
        broadcastRecording(false)
        releaseAll()
        stopSelf()
    }

    private fun broadcastRecording(active: Boolean) {
        sendBroadcast(Intent(FloatingService.ACTION_RECORDING_STATE).apply {
            setPackage(packageName)
            putExtra(FloatingService.EXTRA_RECORDING, active)
        })
    }

    private fun restoreBall() {
        mainHandler.post {
            sendBroadcast(Intent(FloatingService.ACTION_SET_BALL_VISIBLE).apply {
                setPackage(packageName)
                putExtra(FloatingService.EXTRA_VISIBLE, true)
            })
        }
    }

    private fun showToast(msg: String) {
        mainHandler.post {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun releaseAll() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { mediaRecorder?.reset(); mediaRecorder?.release() } catch (_: Exception) {}
        mediaRecorder = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_capture),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("كورة التصوير")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_floating_ball)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        releaseAll()
        handlerThread?.quitSafely()
        super.onDestroy()
    }
}
