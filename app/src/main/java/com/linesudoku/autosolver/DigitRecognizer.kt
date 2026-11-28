package com.linesudoku.autosolver

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Recognizes digits 1..9 across all 81 Sudoku cells and locates the exact
 * on-screen 1..9 keypad button coordinates below the board using ML Kit OCR.
 */
class DigitRecognizer {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeBoard(screen: Bitmap, layout: BoardDetector.DetectedLayout): IntArray {
        val board = IntArray(81) { 0 }

        for (r in 0 until 9) {
            for (c in 0 until 9) {
                val cellBmp = BoardDetector.extractCellBitmapIfNonEmpty(
                    screen,
                    layout.boardRect,
                    r,
                    c
                ) ?: continue

                val digit = recognizeSingleDigit(cellBmp)
                cellBmp.recycle()
                board[r * 9 + c] = digit
            }
        }
        return board
    }

    /**
     * Scans the region below the Sudoku board to detect the exact screen coordinates
     * of the 1..9 number keypad buttons. Handles single-row and multi-row keypads
     * and interpolates any missing/grayed-out digits automatically.
     */
    suspend fun detectKeypadCenters(screen: Bitmap, boardRect: Rect): Array<PointF>? {
        val cropTop = boardRect.bottom.coerceIn(0, screen.height - 1)
        val cropHeight = screen.height - cropTop
        if (cropHeight < 40) return null

        val lowerRegion = Bitmap.createBitmap(screen, 0, cropTop, screen.width, cropHeight)
        return try {
            val found = detectDigitsInRegion(lowerRegion, cropTop)
            if (found.size < 3) return null

            // Check if detected digits form a single horizontal row (standard LINE Sudoku layout)
            val yValues = found.values.map { it.y }.sorted()
            val medianY = yValues[yValues.size / 2]
            val singleRowPoints = found.filter { abs(it.value.y - medianY) < 60f }

            if (singleRowPoints.size >= 3) {
                // Linear fit: x(digit) = x1 + (digit - 1) * step
                val pairs = singleRowPoints.entries.sortedBy { it.key }
                val first = pairs.first()
                val last = pairs.last()
                val digitSpan = (last.key - first.key).coerceAtLeast(1)
                val stepX = (last.value.x - first.value.x) / digitSpan
                val startX = first.value.x - (first.key - 1) * stepX
                val avgY = pairs.map { it.value.y }.average().toFloat()

                Array(9) { idx ->
                    val digit = idx + 1
                    singleRowPoints[digit] ?: PointF(startX + idx * stepX, avgY)
                }
            } else if (found.size == 9) {
                // Multi-row keypad where all 9 digits were directly located
                Array(9) { idx -> found[idx + 1]!! }
            } else {
                null
            }
        } finally {
            lowerRegion.recycle()
        }
    }

    private suspend fun detectDigitsInRegion(region: Bitmap, offsetY: Int): Map<Int, PointF> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(region, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val map = mutableMapOf<Int, PointF>()
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            for (element in line.elements) {
                                val box = element.boundingBox ?: continue
                                val cleaned = normalizeDigits(element.text)
                                    .filter { it in '1'..'9' }
                                if (cleaned.isEmpty()) continue

                                if (cleaned.length == 1) {
                                    val d = cleaned[0].digitToInt()
                                    if (!map.containsKey(d)) {
                                        map[d] = PointF(
                                            box.exactCenterX(),
                                            offsetY + box.exactCenterY()
                                        )
                                    }
                                } else {
                                    // Multiple digits grouped in one OCR element: interpolate X
                                    val charW = box.width().toFloat() / cleaned.length
                                    cleaned.forEachIndexed { idx, ch ->
                                        val d = ch.digitToInt()
                                        if (!map.containsKey(d)) {
                                            map[d] = PointF(
                                                box.left + (idx + 0.5f) * charW,
                                                offsetY + box.exactCenterY()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    cont.resume(map)
                }
                .addOnFailureListener {
                    cont.resume(emptyMap())
                }
        }

    private suspend fun recognizeSingleDigit(bitmap: Bitmap): Int =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val rawText = normalizeDigits(result.text.trim())
                    val digitChar = rawText.firstOrNull { it in '1'..'9' }
                    cont.resume(digitChar?.digitToInt() ?: 0)
                }
                .addOnFailureListener {
                    cont.resume(0)
                }
        }

    private fun normalizeDigits(text: String): String =
        text.replace("l", "1")
            .replace("I", "1")
            .replace("|", "1")
            .replace("O", "0")
            .replace("S", "5")
            .replace("B", "8")
            .replace("Z", "2")
            .replace("g", "9")
            .replace("q", "9")

    fun close() {
        recognizer.close()
    }
}
