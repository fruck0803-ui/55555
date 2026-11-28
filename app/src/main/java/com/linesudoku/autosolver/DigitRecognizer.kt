package com.linesudoku.autosolver

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Recognizes digits 1..9 across all 81 Sudoku cells using ML Kit Text Recognition.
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

    private suspend fun recognizeSingleDigit(bitmap: Bitmap): Int =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val rawText = result.text.trim()
                        .replace("l", "1")
                        .replace("I", "1")
                        .replace("|", "1")
                        .replace("O", "0")
                        .replace("S", "5")
                        .replace("B", "8")
                        .replace("Z", "2")
                        .replace("g", "9")
                        .replace("q", "9")

                    val digitChar = rawText.firstOrNull { it in '1'..'9' }
                    cont.resume(digitChar?.digitToInt() ?: 0)
                }
                .addOnFailureListener {
                    cont.resume(0)
                }
        }

    fun close() {
        recognizer.close()
    }
}
