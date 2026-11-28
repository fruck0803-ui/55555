package com.linesudoku.autosolver

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin Sudoku board detector using grayscale edge/line projection profiles.
 * Finds the 9x9 square grid bounds, cell centers, and estimated 1..9 keypad coordinates.
 */
object BoardDetector {

    data class DetectedLayout(
        val boardRect: Rect,
        val cellCenters: Array<PointF>,     // size 81
        val keypadCenters: Array<PointF>    // index 0..8 -> digits 1..9
    )

    fun detectBoard(screen: Bitmap): DetectedLayout? {
        val width = screen.width
        val height = screen.height

        val boardRect = detectLineYellowBoard(screen)
            ?: detectGrayscaleBoard(screen)
            ?: return null

        val cellW = boardRect.width() / 9f
        val cellH = boardRect.height() / 9f
        val cellCenters = Array(81) { idx ->
            val r = idx / 9
            val c = idx % 9
            PointF(
                boardRect.left + (c + 0.5f) * cellW,
                boardRect.top + (r + 0.5f) * cellH
            )
        }

        val keypadCenters = estimateKeypadCenters(width, height, boardRect)
        return DetectedLayout(boardRect, cellCenters, keypadCenters)
    }

    /**
     * Detects LINE Sudoku's signature warm yellow/gold outer 9x9 grid border
     * (mean RGB ~245, 218, 145) with pixel-accurate alignment.
     */
    private fun detectLineYellowBoard(screen: Bitmap): Rect? {
        val width = screen.width
        val height = screen.height
        val searchTop = (height * 0.15f).toInt()
        val searchBottom = (height * 0.74f).toInt()
        val searchH = searchBottom - searchTop
        if (searchH <= 0) return null

        val pixels = IntArray(width * searchH)
        screen.getPixels(pixels, 0, width, 0, searchTop, width, searchH)

        val rowYellow = IntArray(searchH)
        val colYellow = IntArray(width)

        for (y in 0 until searchH) {
            val rowOff = y * width
            for (x in 0 until width) {
                val c = pixels[rowOff + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r > 195 && g > 165 && (r - b) > 45 && (g - b) > 30) {
                    rowYellow[y]++
                    colYellow[x]++
                }
            }
        }

        val minColRun = (width * 0.30f).toInt()
        val minRowRun = (width * 0.30f).toInt()

        var left = -1
        var right = -1
        for (x in 0 until width) {
            if (colYellow[x] >= minColRun) {
                if (left == -1) left = x
                right = x
            }
        }

        var top = -1
        var bottom = -1
        for (y in 0 until searchH) {
            if (rowYellow[y] >= minRowRun) {
                if (top == -1) top = y
                bottom = y
            }
        }

        if (left == -1 || right == -1 || top == -1 || bottom == -1) return null
        val bw = right - left
        val bh = bottom - top
        if (bw < width * 0.65f || bh < width * 0.65f) return null
        val aspect = bw.toFloat() / bh.toFloat()
        if (aspect !in 0.92f..1.08f) return null

        return Rect(left, searchTop + top, right, searchTop + bottom)
    }

    private fun detectGrayscaleBoard(screen: Bitmap): Rect? {
        val width = screen.width
        val height = screen.height

        // Restrict vertical search to middle band where Sudoku boards appear on mobile screens
        val searchTop = (height * 0.12f).toInt()
        val searchBottom = (height * 0.78f).toInt()
        val searchHeight = searchBottom - searchTop
        if (searchHeight <= 0) return null

        val pixels = IntArray(width * searchHeight)
        screen.getPixels(pixels, 0, width, 0, searchTop, width, searchHeight)

        // Compute horizontal and vertical darkness / edge scores
        val rowScore = IntArray(searchHeight)
        val colScore = IntArray(width)

        for (y in 1 until searchHeight - 1) {
            val rowOffset = y * width
            for (x in 1 until width - 1) {
                val lum = luminance(pixels[rowOffset + x])
                val lumRight = luminance(pixels[rowOffset + x + 1])
                val lumDown = luminance(pixels[rowOffset + width + x])

                // Strong horizontal line -> vertical gradient; strong vertical line -> horizontal gradient
                if (abs(lum - lumDown) > 28) rowScore[y]++
                if (abs(lum - lumRight) > 28) colScore[x]++
            }
        }

        // Find outermost strong vertical borders (left & right of the 9x9 grid)
        val colThreshold = (searchHeight * 0.22f).toInt()
        var left = -1
        var right = -1
        for (x in (width * 0.02f).toInt() until (width * 0.35f).toInt()) {
            if (colScore[x] >= colThreshold) {
                left = x
                break
            }
        }
        for (x in (width * 0.98f).toInt() downTo (width * 0.65f).toInt()) {
            if (colScore[x] >= colThreshold) {
                right = x
                break
            }
        }

        // Fallback if theme lines are low-contrast: assume standard centered 92% width board
        if (left == -1 || right == -1 || (right - left) < width * 0.65f) {
            val margin = (width * 0.04f).toInt()
            left = margin
            right = width - margin
        }

        val boardSize = right - left

        // Find top border matching a square board of size `boardSize`
        val rowThreshold = (boardSize * 0.35f).toInt()
        var bestTop = -1
        var bestPairScore = -1
        for (y in 0 until (searchHeight - boardSize).coerceAtLeast(1)) {
            val bottomCandidate = y + boardSize
            if (bottomCandidate >= searchHeight) break
            val score = rowScore[y] + rowScore[bottomCandidate]
            if (rowScore[y] >= rowThreshold && rowScore[bottomCandidate] >= rowThreshold) {
                if (score > bestPairScore) {
                    bestPairScore = score
                    bestTop = y
                }
            }
        }

        val boardTop = if (bestTop != -1) {
            searchTop + bestTop
        } else {
            // Reasonable mobile Sudoku vertical default
            (height * 0.21f).toInt()
        }

        val boardRect = Rect(left, boardTop, left + boardSize, boardTop + boardSize)
        return if (boardRect.bottom <= height) boardRect else null
    }

    /**
     * LINE Sudoku places the 1..9 number buttons in a single horizontal row
     * below the board and action toolbar.
     */
    private fun estimateKeypadCenters(width: Int, height: Int, boardRect: Rect): Array<PointF> {
        val keypadY = height * 0.869f
        val horizontalMargin = width * 0.04f
        val usableWidth = width - horizontalMargin * 2f
        val keyStep = usableWidth / 9f

        return Array(9) { i ->
            PointF(horizontalMargin + (i + 0.5f) * keyStep, keypadY)
        }
    }

    /**
     * Crops a single cell, strips border lines, checks if it contains a real digit
     * (filtering empty cells and tiny pencil marks), and returns a clean high-contrast
     * padded bitmap optimized for ML Kit OCR.
     */
    fun extractCellBitmapIfNonEmpty(screen: Bitmap, boardRect: Rect, row: Int, col: Int): Bitmap? {
        val cellW = boardRect.width() / 9f
        val cellH = boardRect.height() / 9f

        val padX = (cellW * 0.14f).toInt()
        val padY = (cellH * 0.14f).toInt()

        val x = (boardRect.left + col * cellW).toInt() + padX
        val y = (boardRect.top + row * cellH).toInt() + padY
        val w = max(1, cellW.toInt() - padX * 2)
        val h = max(1, cellH.toInt() - padY * 2)

        if (x < 0 || y < 0 || x + w > screen.width || y + h > screen.height) return null

        val raw = Bitmap.createBitmap(screen, x, y, w, h)
        val pixels = IntArray(w * h)
        raw.getPixels(pixels, 0, w, 0, 0, w, h)

        // Estimate background luminance from the 4 corners of the cropped interior
        val bgLum = (
            luminance(pixels[0]) +
                luminance(pixels[w - 1]) +
                luminance(pixels[(h - 1) * w]) +
                luminance(pixels[h * w - 1])
            ) / 4

        var inkCount = 0
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0

        val binarized = IntArray(w * h)
        for (py in 0 until h) {
            for (px in 0 until w) {
                val lum = luminance(pixels[py * w + px])
                val isInk = abs(lum - bgLum) > 42
                if (isInk) {
                    inkCount++
                    if (px < minX) minX = px
                    if (px > maxX) maxX = px
                    if (py < minY) minY = py
                    if (py > maxY) maxY = py
                    binarized[py * w + px] = Color.BLACK
                } else {
                    binarized[py * w + px] = Color.WHITE
                }
            }
        }
        raw.recycle()

        val inkRatio = inkCount.toFloat() / (w * h)
        val bboxHeightRatio = if (maxY >= minY) (maxY - minY + 1).toFloat() / h else 0f

        // Empty cell or faint background highlight
        if (inkRatio < 0.025f || bboxHeightRatio < 0.35f) {
            return null
        }

        // Render clean black-on-white digit centered inside a 96x96 canvas for accurate OCR
        val cleanDigit = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cleanDigit.setPixels(binarized, 0, w, 0, 0, w, h)

        val padded = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        val scaled = Bitmap.createScaledBitmap(cleanDigit, 64, 64, true)
        canvas.drawBitmap(scaled, 16f, 16f, null)

        cleanDigit.recycle()
        scaled.recycle()
        return padded
    }


    /**
     * Crops a cell interior, checks if it contains a real digit, and soft-normalizes
     * its background to pure white while preserving smooth anti-aliased dark digit strokes.
     * Eliminates colored selection highlights that otherwise create false box edges in OCR.
     */
    fun extractRawCellIfNonEmpty(screen: Bitmap, boardRect: Rect, row: Int, col: Int): Bitmap? {
        val cellW = boardRect.width() / 9f
        val cellH = boardRect.height() / 9f

        val padX = (cellW * 0.14f).toInt()
        val padY = (cellH * 0.14f).toInt()

        val x = (boardRect.left + col * cellW).toInt() + padX
        val y = (boardRect.top + row * cellH).toInt() + padY
        val w = max(1, cellW.toInt() - padX * 2)
        val h = max(1, cellH.toInt() - padY * 2)
        if (x < 0 || y < 0 || x + w > screen.width || y + h > screen.height) return null

        val raw = Bitmap.createBitmap(screen, x, y, w, h)
        val pixels = IntArray(w * h)
        raw.getPixels(pixels, 0, w, 0, 0, w, h)
        raw.recycle()

        // Estimate background luminance from the 8 border samples
        val borderSamples = intArrayOf(
            luminance(pixels[0]),
            luminance(pixels[w / 2]),
            luminance(pixels[w - 1]),
            luminance(pixels[(h / 2) * w]),
            luminance(pixels[(h / 2) * w + w - 1]),
            luminance(pixels[(h - 1) * w]),
            luminance(pixels[(h - 1) * w + w / 2]),
            luminance(pixels[h * w - 1])
        ).sortedArray()
        val bgLum = borderSamples[4]

        var inkCount = 0
        var minY = h
        var maxY = 0
        var maxDiff = 1

        val diffs = IntArray(w * h)
        for (py in 0 until h) {
            for (px in 0 until w) {
                val diff = abs(luminance(pixels[py * w + px]) - bgLum)
                diffs[py * w + px] = diff
                if (diff > maxDiff) maxDiff = diff
                if (diff > 28) {
                    inkCount++
                    if (py < minY) minY = py
                    if (py > maxY) maxY = py
                }
            }
        }

        val inkRatio = inkCount.toFloat() / (w * h)
        val bboxHeightRatio = if (maxY >= minY) (maxY - minY + 1).toFloat() / h else 0f
        if (inkRatio < 0.018f || bboxHeightRatio < 0.30f || maxDiff < 35) {
            return null
        }

        // Soft contrast-stretched grayscale on pure white background
        val outPixels = IntArray(w * h)
        for (i in diffs.indices) {
            val d = diffs[i]
            val gray = if (d < 16) {
                255
            } else {
                val strength = ((d - 16).toFloat() / (maxDiff - 16).coerceAtLeast(1)).coerceIn(0f, 1f)
                (255 * (1f - strength)).toInt().coerceIn(0, 255)
            }
            outPixels[i] = Color.rgb(gray, gray, gray)
        }

        val clean = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        clean.setPixels(outPixels, 0, w, 0, 0, w, h)
        return clean
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
