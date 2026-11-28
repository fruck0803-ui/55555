package com.linesudoku.autosolver

/**
 * High-speed 9x9 Sudoku solver using bitmask constraint propagation and
 * Minimum Remaining Values (MRV) heuristic backtracking.
 * Verifies that the recognized board has EXACTLY ONE unique solution before
 * returning moves—preventing wrong answers caused by missed OCR clues.
 */
object SudokuSolver {

    data class Move(val row: Int, val col: Int, val digit: Int)

    enum class FailureReason {
        NONE,
        TOO_FEW_CLUES,
        CONFLICT_OR_UNSOLVABLE,
        MULTIPLE_SOLUTIONS
    }

    data class SolveResult(
        val success: Boolean,
        val solvedBoard: IntArray? = null,
        val moves: List<Move> = emptyList(),
        val failureReason: FailureReason = FailureReason.NONE,
        val errorMessage: String? = null
    )

    fun solve(initialBoard: IntArray): SolveResult {
        if (initialBoard.size != 81) {
            return SolveResult(
                false,
                failureReason = FailureReason.CONFLICT_OR_UNSOLVABLE,
                errorMessage = "盤面長度錯誤（非 81 格）"
            )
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
                return SolveResult(
                    false,
                    failureReason = FailureReason.CONFLICT_OR_UNSOLVABLE,
                    errorMessage = "發現無效數字：$digit"
                )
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
                    failureReason = FailureReason.CONFLICT_OR_UNSOLVABLE,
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
                failureReason = FailureReason.TOO_FEW_CLUES,
                errorMessage = "僅辨識到 $givenCount 格（需至少 17 格）"
            )
        }

        if (emptyCount == 0) {
            return SolveResult(true, solvedBoard = board, moves = emptyList())
        }

        // Count up to 2 solutions to guarantee the recognized clues uniquely define the puzzle
        val state = SearchState()
        searchSolutions(board, rowMask, colMask, boxMask, state)

        if (state.solutionCount == 0 || state.firstSolution == null) {
            return SolveResult(
                false,
                failureReason = FailureReason.CONFLICT_OR_UNSOLVABLE,
                errorMessage = "此盤面無解，代表有數字辨識錯誤"
            )
        }

        if (state.solutionCount > 1) {
            return SolveResult(
                false,
                failureReason = FailureReason.MULTIPLE_SOLUTIONS,
                errorMessage = "盤面有多組解（代表有漏認數字），已中止避免填錯"
            )
        }

        val solved = state.firstSolution!!
        val moves = mutableListOf<Move>()
        for (idx in 0 until 81) {
            if (initialBoard[idx] == 0) {
                moves.add(Move(idx / 9, idx % 9, solved[idx]))
            }
        }
        return SolveResult(true, solvedBoard = solved, moves = moves)
    }

    private class SearchState {
        var solutionCount = 0
        var firstSolution: IntArray? = null
    }

    private fun searchSolutions(
        board: IntArray,
        rowMask: IntArray,
        colMask: IntArray,
        boxMask: IntArray,
        state: SearchState
    ) {
        if (state.solutionCount >= 2) return

        var bestIdx = -1
        var bestCandidates = 0
        var minCount = 10

        for (idx in 0 until 81) {
            if (board[idx] != 0) continue
            val r = idx / 9
            val c = idx % 9
            val b = (r / 3) * 3 + (c / 3)

            val used = rowMask[r] or colMask[c] or boxMask[b]
            val available = used.inv() and 0x3FE
            val count = Integer.bitCount(available)

            if (count == 0) return
            if (count < minCount) {
                minCount = count
                bestIdx = idx
                bestCandidates = available
                if (count == 1) break
            }
        }

        if (bestIdx == -1) {
            state.solutionCount++
            if (state.firstSolution == null) {
                state.firstSolution = board.copyOf()
            }
            return
        }

        val r = bestIdx / 9
        val c = bestIdx % 9
        val b = (r / 3) * 3 + (c / 3)

        var candidates = bestCandidates
        while (candidates != 0 && state.solutionCount < 2) {
            val bit = candidates and -candidates
            val digit = Integer.numberOfTrailingZeros(bit)

            board[bestIdx] = digit
            rowMask[r] = rowMask[r] or bit
            colMask[c] = colMask[c] or bit
            boxMask[b] = boxMask[b] or bit

            searchSolutions(board, rowMask, colMask, boxMask, state)

            board[bestIdx] = 0
            rowMask[r] = rowMask[r] xor bit
            colMask[c] = colMask[c] xor bit
            boxMask[b] = boxMask[b] xor bit

            candidates = candidates xor bit
        }
    }
}
