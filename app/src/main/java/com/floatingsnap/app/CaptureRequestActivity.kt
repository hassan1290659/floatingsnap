package com.floatingsnap.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Transparent helper activity that requests a fresh single-use MediaProjection
 * token (required on Android 14+ for every capture/recording session) and forwards
 * it to CaptureService.
 */
class CaptureRequestActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_SCREENSHOT = "screenshot"
        const val MODE_RECORD = "record"
        private const val REQ_PROJECTION = 1001
    }

    private var requestedMode: String = MODE_SCREENSHOT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        requestedMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SCREENSHOT

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PROJECTION && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                action = if (requestedMode == MODE_RECORD) {
                    CaptureService.ACTION_START_RECORD
                } else {
                    CaptureService.ACTION_TAKE_SCREENSHOT
                }
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        } else {
            // Show floating ball back if user canceled
            sendBroadcast(Intent(FloatingService.ACTION_SET_BALL_VISIBLE).apply {
                setPackage(packageName)
                putExtra(FloatingService.EXTRA_VISIBLE, true)
            })
        }
        finishAndRemoveTask()
        overridePendingTransition(0, 0)
    }
}
