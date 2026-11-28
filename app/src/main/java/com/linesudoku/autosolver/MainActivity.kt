package com.linesudoku.autosolver

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.linesudoku.autosolver.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, OverlayControlService::class.java).apply {
                putExtra(OverlayControlService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayControlService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, "懸浮控制器已啟動，請切換到 LINE 數獨", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "需要螢幕擷取權限才能辨識棋盤", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnGrantAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.seekBarDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val delayMs = (50 + progress).toLong()
                ScreenCaptureManager.clickDelayMs = delayMs
                binding.tvDelayLabel.text = "點擊間隔延遲：$delayMs ms（避免動畫漏點）"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.switchNumberFirst.setOnCheckedChangeListener { _, isChecked ->
            ScreenCaptureManager.numberFirstMode = isChecked
        }

        binding.btnStartOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "請先開啟「懸浮視窗權限」", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!SudokuAccessibilityService.isEnabled()) {
                Toast.makeText(this, "請先開啟「無障礙點擊服務」", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val projectionManager =
                getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
    }

    private fun refreshPermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val accessibilityOk = SudokuAccessibilityService.isEnabled()

        binding.tvOverlayStatus.text =
            if (overlayOk) "1. 懸浮視窗權限：已開啟 ✓" else "1. 懸浮視窗權限：未開啟"
        binding.tvAccessibilityStatus.text =
            if (accessibilityOk) "2. 無障礙點擊服務：已開啟 ✓" else "2. 無障礙點擊服務：未開啟"
    }
}
