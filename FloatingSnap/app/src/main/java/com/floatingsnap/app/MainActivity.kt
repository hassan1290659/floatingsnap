package com.floatingsnap.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var btnToggleBall: MaterialButton
    private lateinit var btnOverlayPerm: MaterialButton
    private lateinit var switchAudio: SwitchMaterial

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        btnToggleBall = findViewById(R.id.btnToggleBall)
        btnOverlayPerm = findViewById(R.id.btnOverlayPerm)
        switchAudio = findViewById(R.id.switchAudio)

        switchAudio.isChecked = AppPrefs.isRecordAudioEnabled(this)
        switchAudio.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.setRecordAudioEnabled(this, isChecked)
            if (isChecked) requestOptionalPermissions()
        }

        btnOverlayPerm.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "صلاحية الظهور فوق التطبيقات مفعّلة بالفعل", Toast.LENGTH_SHORT).show()
            }
        }

        btnToggleBall.setOnClickListener {
            if (FloatingService.isRunning) {
                stopService(Intent(this, FloatingService::class.java))
                tvStatus.text = "الحالة: متوقفة"
                btnToggleBall.text = "تشغيل الكورة العايمة"
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "من فضلك فعّل صلاحية الظهور فوق التطبيقات الأول", Toast.LENGTH_LONG).show()
                    btnOverlayPerm.performClick()
                    return@setOnClickListener
                }
                requestOptionalPermissions()
                val intent = Intent(this, FloatingService::class.java)
                ContextCompat.startForegroundService(this, intent)
                Toast.makeText(this, "تم تشغيل الكورة العايمة!", Toast.LENGTH_SHORT).show()
                updateUi()
                moveTaskToBack(true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun updateUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        btnOverlayPerm.text = if (hasOverlay) "✓ صلاحية الظهور مفعّلة" else "السماح بالظهور فوق التطبيقات"
        if (FloatingService.isRunning) {
            tvStatus.text = "الحالة: الكورة شغالة على الشاشة"
            btnToggleBall.text = "إيقاف الكورة العايمة"
        } else {
            tvStatus.text = "الحالة: متوقفة"
            btnToggleBall.text = "تشغيل الكورة العايمة"
        }
    }

    private fun requestOptionalPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (AppPrefs.isRecordAudioEnabled(this)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.RECORD_AUDIO)
            }
        }
        if (needed.isNotEmpty()) {
            permissionsLauncher.launch(needed.toTypedArray())
        }
    }
}
