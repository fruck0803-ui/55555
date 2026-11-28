package com.linesudoku.autosolver

/**
 * High-speed 9x9 Sudoku solver using bitmask constraint propagation and
 * Minimum Remaining Values (MRV) heuristic backtracking.
 */
object SudokuSolver {

    data class Move(val row: Int, val col: Int, val digit: Int)

    data class SolveResult(
        val success: Boolean,
        val solvedBoard: IntArray? = null,
        val moves: List<Move> = emptyList(),
        val errorMessage: String? = null
    )

    fun solve(initialBoard: IntArray): SolveResult {
        if (initialBoard.size != 81) {
            return SolveResult(false, errorMessage = "盤面長度錯誤（非 81 格）")
        }

        val board = initialBoard.copyOf()
        val rowMask = IntArray(9)
        val colMask = IntArray(9)
        val boxMask = IntArray(9)
        var emptyCount = 0

        for (idx in 0 until 81) {
            val digit = board[idx]
            if (digit == 0) {
                emptyCount++
                continue
            }
            if (digit !in 1..9) {
                return SolveResult(false, errorMessage = "發現無效數字：$digit")
            }
            val r = idx / 9
            val c = idx % 9
            val b = (r / 3) * 3 + (c / 3)
            val bit = 1 shl digit

            if ((rowMask[r] and bit) != 0 ||
                (colMask[c] and bit) != 0 ||
                (boxMask[b] and bit) != 0
            ) {
                return SolveResult(
                    false,
                    errorMessage = "辨識盤面衝突（列 ${r + 1} 行 ${c + 1} 數字 $digit 重複）"
                )
            }
            rowMask[r] = rowMask[r] or bit
            colMask[c] = colMask[c] or bit
            boxMask[b] = boxMask[b] or bit
        }

        val givenCount = 81 - emptyCount
        if (givenCount < 17) {
            return SolveResult(
                false,
                errorMessage = "僅辨識到 $givenCount 格（需至少 17 格），已停止填答"
            )
        }

        if (emptyCount == 0) {
            return SolveResult(true, solvedBoard = board, moves = emptyList())
        }

        if (!backtrack(board, rowMask, colMask, boxMask)) {
            return SolveResult(false, errorMessage = "此盤面無解，可能是數字辨識有誤")
        }

        val moves = mutableListOf<Move>()
        for (idx in 0 until 81) {
            if (initialBoard[idx] == 0) {
                moves.add(Move(idx / 9, idx % 9, board[idx]))
            }
        }
        return SolveResult(true, solvedBoard = board, moves = moves)
    }

    private fun backtrack(
        board: IntArray,
        rowMask: IntArray,
        colMask: IntArray,
        boxMask: IntArray
    ): Boolean {
        var bestIdx = -1
        var bestCandidates = 0
        var minCount = 10

        for (idx in 0 until 81) {
            if (board[idx] != 0) continue
            val r = idx / 9
            val c = idx % 9
            val b = (r / 3) * 3 + (c / 3)

            // Bits 1..9 represent digits 1..9
            val used = rowMask[r] or colMask[c] or boxMask[b]
            val available = used.inv() and 0x3FE
            val count = Integer.bitCount(available)

            if (count == 0) return false
            if (count < minCount) {
                minCount = count
                bestIdx = idx
                bestCandidates = available
                if (count == 1) break
            }
        }

        if (bestIdx == -1) return true

        val r = bestIdx / 9
        val c = bestIdx % 9
        val b = (r / 3) * 3 + (c / 3)

        var candidates = bestCandidates
        while (candidates != 0) {
            val bit = candidates and -candidates
            val digit = Integer.numberOfTrailingZeros(bit)

            board[bestIdx] = digit
            rowMask[r] = rowMask[r] or bit
            colMask[c] = colMask[c] or bit
            boxMask[b] = boxMask[b] or bit

            if (backtrack(board, rowMask, colMask, boxMask)) {
                return true
            }

            board[bestIdx] = 0
            rowMask[r] = rowMask[r] xor bit
            colMask[c] = colMask[c] xor bit
            boxMask[b] = boxMask[b] xor bit

            candidates = candidates xor bit
        }
        return false
    }
}
