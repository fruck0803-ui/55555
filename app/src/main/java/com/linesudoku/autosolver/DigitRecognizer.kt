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

        val left = rect.left.coerceIn(0, screen.width - 1)
        val top = rect.top.coerceIn(0, screen.height - 1)
        val width = rect.width().coerceAtMost(screen.width - left)
        val height = rect.height().coerceAtMost(screen.height - top)
        if (width <= 0 || height <= 0) return board

        // Stage 1: Whole-board OCR on the natural (non-binarized) cropped board
        val boardCrop = Bitmap.createBitmap(screen, left, top, width, height)
        try {
            val scale = if (width < 900) 2f else 1f
            val ocrBmp = if (scale > 1f) {
                Bitmap.createScaledBitmap(
                    boardCrop,
                    (width * scale).toInt(),
                    (height * scale).toInt(),
                    true
                )
            } else {
                boardCrop
            }

            val cellW = ocrBmp.width / 9f
            val cellH = ocrBmp.height / 9f
            val detections = recognizeAllElements(ocrBmp)
            if (ocrBmp !== boardCrop) ocrBmp.recycle()

            for ((box, rawText) in detections) {
                val cleaned = normalizeDigits(rawText).filter { it in '1'..'9' }
                if (cleaned.isEmpty()) continue

                if (cleaned.length == 1) {
                    val col = (box.exactCenterX() / cellW).toInt()
                    val row = (box.exactCenterY() / cellH).toInt()
                    if (row in 0..8 && col in 0..8) {
                        board[row * 9 + col] = cleaned[0].digitToInt()
                    }
                } else {
                    val charW = box.width().toFloat() / cleaned.length
                    cleaned.forEachIndexed { idx, ch ->
                        val cx = box.left + (idx + 0.5f) * charW
                        val cy = box.exactCenterY()
                        val col = (cx / cellW).toInt()
                        val row = (cy / cellH).toInt()
                        if (row in 0..8 && col in 0..8 && board[row * 9 + col] == 0) {
                            board[row * 9 + col] = ch.digitToInt()
                        }
                    }
                }
            }
        } finally {
            boardCrop.recycle()
        }

        // Stage 2: Find any cells that visibly contain ink but were missed in Stage 1,
        // pack them into a clean spaced horizontal strip, and run ML Kit once per batch.
        val missedCells = mutableListOf<Pair<Int, Bitmap>>()
        for (r in 0 until 9) {
            for (c in 0 until 9) {
                if (board[r * 9 + c] != 0) continue
                val cellBmp = BoardDetector.extractRawCellIfNonEmpty(screen, rect, r, c) ?: continue
                missedCells.add((r * 9 + c) to cellBmp)
            }
        }

        if (missedCells.isNotEmpty()) {
            try {
                val batchSize = 9
                for (start in missedCells.indices step batchSize) {
                    val batch = missedCells.subList(
                        start,
                        (start + batchSize).coerceAtMost(missedCells.size)
                    )
                    recognizeStripBatch(batch, board)
                }
            } finally {
                missedCells.forEach { it.second.recycle() }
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
        val cropTop = boardRect.bottom.coerceIn(0, screen.height - 1)
        val cropHeight = screen.height - cropTop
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
