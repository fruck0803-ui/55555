package com.linesudoku.autosolver

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service displaying the draggable floating control bar and orchestrating
 * capture -> board detection -> digit recognition -> solving -> automated tapping.
 */
class OverlayControlService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "line_sudoku_autosolver_channel"
        private const val NOTIFICATION_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private lateinit var tvStatus: TextView

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var solveJob: Job? = null
    private val recognizer = DigitRecognizer()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            ScreenCaptureManager.start(this, resultCode, resultData)
        }

        if (overlayView == null) {
            showOverlay()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "數獨自動解題控制服務",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LINE 數獨自動解題運作中")
            .setContentText("點擊懸浮視窗即可開始自動填答")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun showOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_control, null)
        overlayView = view
        tvStatus = view.findViewById(R.id.tvOverlayInfo)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 120
        }

        val dragHandle = view.findViewById<View>(R.id.tvDragHandle)
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        view.findViewById<Button>(R.id.btnRunSolve).setOnClickListener {
            startSolvePipeline()
        }

        view.findViewById<Button>(R.id.btnStopSolve).setOnClickListener {
            solveJob?.cancel()
            updateStatus("已停止")
        }

        view.findViewById<View>(R.id.btnCloseOverlay).setOnClickListener {
            stopSelf()
        }

        windowManager.addView(view, params)
    }

    private fun startSolvePipeline() {
        val accessibility = SudokuAccessibilityService.instance
        if (accessibility == null) {
            updateStatus("請先開無障礙")
            return
        }
        if (!ScreenCaptureManager.isReady()) {
            updateStatus("未授權截圖")
            return
        }

        solveJob?.cancel()
        solveJob = serviceScope.launch {
            try {
                updateStatus("擷取畫面...")
                overlayView?.visibility = View.INVISIBLE
                delay(120)
                val screen = withContext(Dispatchers.Default) {
                    ScreenCaptureManager.captureBitmap()
                }
                overlayView?.visibility = View.VISIBLE

                if (screen == null) {
                    updateStatus("截圖失敗")
                    return@launch
                }

                updateStatus("偵測棋盤...")
                val layout = withContext(Dispatchers.Default) {
                    BoardDetector.detectBoard(screen)
                }
                if (layout == null) {
                    screen.recycle()
                    updateStatus("找不到棋盤")
                    return@launch
                }

                updateStatus("定位數字鍵...")
                val detectedKeypad = withContext(Dispatchers.Default) {
                    recognizer.detectKeypadCenters(screen, layout.boardRect)
                } ?: layout.keypadCenters

                updateStatus("辨識數字...")
                val board = withContext(Dispatchers.Default) {
                    recognizer.recognizeBoard(screen, layout)
                }
                screen.recycle()

                val recognizedCount = board.count { it in 1..9 }
                updateStatus("辨識${recognizedCount}格 求解中")
                val result = withContext(Dispatchers.Default) {
                    SudokuSolver.solve(board)
                }

                if (!result.success) {
                    val msg = when (result.failureReason) {
                        SudokuSolver.FailureReason.TOO_FEW_CLUES -> "只認到${recognizedCount}格"
                        SudokuSolver.FailureReason.MULTIPLE_SOLUTIONS -> "有漏認(${recognizedCount}格)重試"
                        else -> "辨識有誤(${recognizedCount}格)"
                    }
                    updateStatus(msg)
                    return@launch
                }

                val moves = result.moves
                if (moves.isEmpty()) {
                    updateStatus("盤面已完成")
                    return@launch
                }

                updateStatus("自動填入 0/${moves.size}")
                if (ScreenCaptureManager.numberFirstMode) {
                    // Number-first mode: tap digit 1..9 once, then tap all target cells for that digit
                    var filled = 0
                    val grouped = moves.groupBy { it.digit }
                    for (digit in 1..9) {
                        val digitMoves = grouped[digit] ?: continue
                        if (!isActive) break
                        val keyPoint = detectedKeypad[digit - 1]
                        accessibility.tap(keyPoint.x, keyPoint.y)
                        for (move in digitMoves) {
                            if (!isActive) break
                            val cellPoint = layout.cellCenters[move.row * 9 + move.col]
                            accessibility.tap(cellPoint.x, cellPoint.y)
                            filled++
                            if (filled % 3 == 0 || filled == moves.size) {
                                updateStatus("自動填入 $filled/${moves.size}")
                            }
                        }
                    }
                } else {
                    // Standard mode: tap cell -> tap digit key
                    for ((index, move) in moves.withIndex()) {
                        if (!isActive) break
                        val cellPoint = layout.cellCenters[move.row * 9 + move.col]
                        val keyPoint = detectedKeypad[move.digit - 1]

                        accessibility.tap(cellPoint.x, cellPoint.y)
                        if (!isActive) break
                        accessibility.tap(keyPoint.x, keyPoint.y)

                        if ((index + 1) % 3 == 0 || index == moves.lastIndex) {
                            updateStatus("自動填入 ${index + 1}/${moves.size}")
                        }
                    }
                }

                if (isActive) {
                    updateStatus("完成！")
                }
            } catch (e: Exception) {
                overlayView?.visibility = View.VISIBLE
                updateStatus("中斷")
            }
        }
    }

    private fun updateStatus(text: String) {
        if (::tvStatus.isInitialized) {
            tvStatus.text = text
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        solveJob?.cancel()
        serviceScope.cancel()
        recognizer.close()
        ScreenCaptureManager.stop()
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
