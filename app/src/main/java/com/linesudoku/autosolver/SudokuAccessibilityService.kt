package com.linesudoku.autosolver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.random.Random

/**
 * Root-free touch automation via Android AccessibilityService.
 */
class SudokuAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SudokuAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not required; taps are triggered explicitly by OverlayControlService.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
    }

    suspend fun tap(x: Float, y: Float, jitterPx: Int = 5): Boolean {
        val offsetX = Random.nextInt(-jitterPx, jitterPx + 1)
        val offsetY = Random.nextInt(-jitterPx, jitterPx + 1)
        val targetX = (x + offsetX).coerceAtLeast(1f)
        val targetY = (y + offsetY).coerceAtLeast(1f)

        val path = Path().apply {
            moveTo(targetX, targetY)
        }
        val strokeDuration = Random.nextLong(28L, 52L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, strokeDuration))
            .build()

        val dispatched = suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!ok && cont.isActive) {
                cont.resume(false)
            }
        }

        val baseDelay = ScreenCaptureManager.clickDelayMs
        val randomizedDelay = baseDelay + Random.nextLong(-15L, 35L)
        delay(randomizedDelay.coerceAtLeast(40L))
        return dispatched
    }
}
