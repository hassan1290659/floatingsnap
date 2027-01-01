package com.floatingsnap.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        var isRunning = false
        var isRecording = false

        const val CHANNEL_ID = "floating_ball_channel"
        const val NOTIF_ID = 101

        const val ACTION_SHOW_PREVIEW = "com.floatingsnap.app.SHOW_PREVIEW"
        const val ACTION_SET_BALL_VISIBLE = "com.floatingsnap.app.SET_BALL_VISIBLE"
        const val ACTION_RECORDING_STATE = "com.floatingsnap.app.RECORDING_STATE"

        const val EXTRA_IMAGE_URI = "image_uri"
        const val EXTRA_VISIBLE = "visible"
        const val EXTRA_RECORDING = "recording"
        const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var floatingView: View
    private lateinit var ballContainer: FrameLayout
    private lateinit var ballIcon: ImageView
    private lateinit var menuPanel: LinearLayout
    private lateinit var btnRecord: ImageButton

    private var previewView: View? = null
    private val handler = Handler(Looper.getMainLooper())
    private var menuExpanded = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_SHOW_PREVIEW -> {
                    val uriStr = intent.getStringExtra(EXTRA_IMAGE_URI) ?: return
                    floatingView.visibility = View.VISIBLE
                    showScreenshotPreview(Uri.parse(uriStr))
                }
                ACTION_SET_BALL_VISIBLE -> {
                    val visible = intent.getBooleanExtra(EXTRA_VISIBLE, true)
                    floatingView.visibility = if (visible) View.VISIBLE else View.INVISIBLE
                }
                ACTION_RECORDING_STATE -> {
                    isRecording = intent.getBooleanExtra(EXTRA_RECORDING, false)
                    updateBallRecordingUi()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        inflateFloatingBall()

        val filter = IntentFilter().apply {
            addAction(ACTION_SHOW_PREVIEW)
            addAction(ACTION_SET_BALL_VISIBLE)
            addAction(ACTION_RECORDING_STATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun inflateFloatingBall() {
        floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_ball, null)
        ballContainer = floatingView.findViewById(R.id.ballContainer)
        ballIcon = floatingView.findViewById(R.id.ballIcon)
        menuPanel = floatingView.findViewById(R.id.menuPanel)
        val btnScreenshot = floatingView.findViewById<ImageButton>(R.id.btnScreenshot)
        btnRecord = floatingView.findViewById(R.id.btnRecord)
        val btnClose = floatingView.findViewById<ImageButton>(R.id.btnCloseBall)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDrag = false

        ballContainer.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDrag = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        isDrag = true
                    }
                    if (isDrag) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(floatingView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDrag) {
                        if (isRecording) {
                            // Quick tap stops recording immediately
                            stopRecording()
                        } else {
                            toggleMenu()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        btnScreenshot.setOnClickListener {
            collapseMenu()
            dismissPreview()
            floatingView.visibility = View.INVISIBLE
            handler.postDelayed({
                val req = Intent(this, CaptureRequestActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    putExtra(CaptureRequestActivity.EXTRA_MODE, CaptureRequestActivity.MODE_SCREENSHOT)
                }
                startActivity(req)
            }, 180)
        }

        btnRecord.setOnClickListener {
            collapseMenu()
            if (isRecording) {
                stopRecording()
            } else {
                val req = Intent(this, CaptureRequestActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    putExtra(CaptureRequestActivity.EXTRA_MODE, CaptureRequestActivity.MODE_RECORD)
                }
                startActivity(req)
            }
        }

        btnClose.setOnClickListener {
            if (isRecording) stopRecording()
            stopSelf()
        }

        windowManager.addView(floatingView, params)
    }

    private fun stopRecording() {
        val stopIntent = Intent(this, CaptureService::class.java).apply {
            action = CaptureService.ACTION_STOP_RECORD
        }
        startService(stopIntent)
    }

    private fun toggleMenu() {
        menuExpanded = !menuExpanded
        menuPanel.visibility = if (menuExpanded) View.VISIBLE else View.GONE
    }

    private fun collapseMenu() {
        menuExpanded = false
        menuPanel.visibility = View.GONE
    }

    private fun updateBallRecordingUi() {
        if (isRecording) {
            ballContainer.setBackgroundResource(R.drawable.bg_floating_ball_recording)
            ballIcon.setImageResource(R.drawable.ic_stop)
            btnRecord.setImageResource(R.drawable.ic_stop)
        } else {
            ballContainer.setBackgroundResource(R.drawable.bg_floating_ball)
            ballIcon.setImageResource(R.drawable.ic_floating_ball)
            btnRecord.setImageResource(R.drawable.ic_record)
        }
    }

    @SuppressLint("InflateParams")
    private fun showScreenshotPreview(imageUri: Uri) {
        dismissPreview()
        val view = LayoutInflater.from(this).inflate(R.layout.layout_screenshot_preview, null)
        val ivPreview = view.findViewById<ImageView>(R.id.ivPreview)
        val btnSendGemini = view.findViewById<Button>(R.id.btnSendGemini)
        val btnShareOther = view.findViewById<Button>(R.id.btnShareOther)
        val btnDismiss = view.findViewById<ImageButton>(R.id.btnDismissPreview)

        ivPreview.setImageURI(imageUri)

        btnSendGemini.setOnClickListener {
            sendImageToGemini(imageUri)
            dismissPreview()
        }

        btnShareOther.setOnClickListener {
            shareImageChooser(imageUri)
            dismissPreview()
        }

        btnDismiss.setOnClickListener { dismissPreview() }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val previewParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 140
        }

        previewView = view
        windowManager.addView(view, previewParams)

        // Auto-hide after 12 seconds if ignored
        handler.postDelayed({ dismissPreview() }, 12_000)
    }

    private fun dismissPreview() {
        previewView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) { }
            previewView = null
        }
    }

    private fun sendImageToGemini(imageUri: Uri) {
        val directIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = ClipData.newRawUri("screenshot", imageUri)
            setPackage(GEMINI_PACKAGE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (directIntent.resolveActivity(packageManager) != null) {
                startActivity(directIntent)
            } else {
                Toast.makeText(this, "جاري فتح قائمة المشاركة لإرسال الصورة لـ Gemini", Toast.LENGTH_SHORT).show()
                shareImageChooser(imageUri)
            }
        } catch (_: Exception) {
            shareImageChooser(imageUri)
        }
    }

    private fun shareImageChooser(imageUri: Uri) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = ClipData.newRawUri("screenshot", imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "إرسال السكرين شوت").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(chooser)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_overlay),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("كورة التصوير شغالة")
            .setContentText("اضغط على الكورة لعمل سكرين شوت أو تسجيل فيديو")
            .setSmallIcon(R.drawable.ic_floating_ball)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        dismissPreview()
        try {
            windowManager.removeView(floatingView)
        } catch (_: Exception) { }
        try {
            unregisterReceiver(receiver)
        } catch (_: Exception) { }
        super.onDestroy()
    }
}
