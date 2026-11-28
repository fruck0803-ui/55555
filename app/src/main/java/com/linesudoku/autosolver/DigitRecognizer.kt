package com.linesudoku.autosolver

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Recognizes digits 1..9 across the 9x9 Sudoku board using a 2-stage ML Kit OCR pipeline:
 * 1) Full-board natural RGB OCR (high context, preserves anti-aliasing).
 * 2) Composite horizontal-strip OCR for any remaining non-empty cells missed in Stage 1
 *    (avoids ML Kit's tendency to ignore isolated single-character bitmaps).
 * Also locates the exact on-screen 1..9 keypad button coordinates below the board.
 */
class DigitRecognizer {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeBoard(screen: Bitmap, layout: BoardDetector.DetectedLayout): IntArray {
        val board = IntArray(81) { 0 }
        val rect = layout.boardRect
        val ambiguousCells = mutableListOf<Pair<Int, Bitmap>>()

        // Stage 1: Exact LINE Sudoku 16x20 template matching (fast & immune to ML Kit misreads)
        for (r in 0 until 9) {
            for (c in 0 until 9) {
                val match = LineSudokuTemplateMatcher.matchCell(screen, rect, r, c)
                if (match.isEmpty) continue
                if (match.score >= 0.72f && match.digit in 1..9) {
                    board[r * 9 + c] = match.digit
                } else {
                    val cellBmp = BoardDetector.extractRawCellIfNonEmpty(screen, rect, r, c)
                    if (cellBmp != null) {
                        ambiguousCells.add((r * 9 + c) to cellBmp)
                    } else if (match.digit in 1..9) {
                        board[r * 9 + c] = match.digit
                    }
                }
            }
        }

        // Stage 2: ML Kit strip OCR fallback only if any non-empty cell had low template score
        if (ambiguousCells.isNotEmpty()) {
            try {
                val batchSize = 9
                for (start in ambiguousCells.indices step batchSize) {
                    val batch = ambiguousCells.subList(
                        start,
                        (start + batchSize).coerceAtMost(ambiguousCells.size)
                    )
                    recognizeStripBatch(batch, board)
                }
            } finally {
                ambiguousCells.forEach { it.second.recycle() }
            }
        }

        return board
    }

    private suspend fun recognizeStripBatch(
        batch: List<Pair<Int, Bitmap>>,
        board: IntArray
    ) {
        val slotW = 120
        val slotH = 140
        val pad = 24
        val totalW = pad + batch.size * slotW + pad
        val strip = Bitmap.createBitmap(totalW, slotH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)
        canvas.drawColor(Color.WHITE)

        batch.forEachIndexed { idx, (_, bmp) ->
            val scaled = Bitmap.createScaledBitmap(bmp, 84, 84, true)
            val left = pad + idx * slotW + (slotW - 84) / 2f
            val top = (slotH - 84) / 2f
            canvas.drawBitmap(scaled, left, top, null)
            scaled.recycle()
        }

        val detections = recognizeAllElements(strip)
        strip.recycle()

        for ((box, rawText) in detections) {
            val cleaned = normalizeDigits(rawText).filter { it in '1'..'9' }
            if (cleaned.isEmpty()) continue
            val charW = box.width().toFloat() / cleaned.length
            cleaned.forEachIndexed { i, ch ->
                val cx = box.left + (i + 0.5f) * charW
                val slotIdx = ((cx - pad) / slotW).toInt()
                if (slotIdx in batch.indices) {
                    val cellIdx = batch[slotIdx].first
                    if (board[cellIdx] == 0) {
                        board[cellIdx] = ch.digitToInt()
                    }
                }
            }
        }
    }

    /**
     * Scans the region below the Sudoku board to detect the exact screen coordinates
     * of the 1..9 number keypad buttons.
     */
    suspend fun detectKeypadCenters(screen: Bitmap, boardRect: Rect): Array<PointF>? {
        val cropTop = (boardRect.bottom + (screen.height - boardRect.bottom) * 0.25f)
            .toInt().coerceIn(0, screen.height - 1)
        val cropBottom = (screen.height * 0.925f).toInt().coerceIn(cropTop + 1, screen.height)
        val cropHeight = cropBottom - cropTop
        if (cropHeight < 40) return null

        val lowerRegion = Bitmap.createBitmap(screen, 0, cropTop, screen.width, cropHeight)
        return try {
            val found = detectDigitsInRegion(lowerRegion, cropTop)
            if (found.size < 3) return null

            val yValues = found.values.map { it.y }.sorted()
            val medianY = yValues[yValues.size / 2]
            val singleRowPoints = found.filter { abs(it.value.y - medianY) < 60f }

            if (singleRowPoints.size >= 3) {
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
                Array(9) { idx -> found[idx + 1]!! }
            } else {
                null
            }
        } finally {
            lowerRegion.recycle()
        }
    }

    private suspend fun detectDigitsInRegion(region: Bitmap, offsetY: Int): Map<Int, PointF> {
        val elements = recognizeAllElements(region)
        val map = mutableMapOf<Int, PointF>()
        for ((box, text) in elements) {
            val cleaned = normalizeDigits(text).filter { it in '1'..'9' }
            if (cleaned.isEmpty()) continue

            if (cleaned.length == 1) {
                val d = cleaned[0].digitToInt()
                if (!map.containsKey(d)) {
                    map[d] = PointF(box.exactCenterX(), offsetY + box.exactCenterY())
                }
            } else {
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
        return map
    }

    private suspend fun recognizeAllElements(bitmap: Bitmap): List<Pair<Rect, String>> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val out = mutableListOf<Pair<Rect, String>>()
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            for (element in line.elements) {
                                val box = element.boundingBox ?: continue
                                out.add(box to element.text)
                            }
                        }
                    }
                    cont.resume(out)
                }
                .addOnFailureListener {
                    cont.resume(emptyList())
                }
        }

    private fun normalizeDigits(text: String): String =
        text.replace("l", "1")
            .replace("I", "1")
            .replace("|", "1")
            .replace("!", "1")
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
