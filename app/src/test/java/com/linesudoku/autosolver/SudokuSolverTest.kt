package com.linesudoku.autosolver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SudokuSolverTest {

    @Test
    fun solvesHardSudokuCorrectly() {
        val puzzle = intArrayOf(
            8, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 3, 6, 0, 0, 0, 0, 0,
            0, 7, 0, 0, 9, 0, 2, 0, 0,
            0, 5, 0, 0, 0, 7, 0, 0, 0,
            0, 0, 0, 0, 4, 5, 7, 0, 0,
            0, 0, 0, 1, 0, 0, 0, 3, 0,
            0, 0, 1, 0, 0, 0, 0, 6, 8,
            0, 0, 8, 5, 0, 0, 0, 1, 0,
            0, 9, 0, 0, 0, 0, 4, 0, 0
        )

        val result = SudokuSolver.solve(puzzle)
        assertTrue(result.success)
        assertNotNull(result.solvedBoard)
        assertEquals(60, result.moves.size)
        assertTrue(result.solvedBoard!!.all { it in 1..9 })
    }

    @Test
    fun rejectsConflictingBoard() {
        val invalid = IntArray(81) { 0 }
        invalid[0] = 5
        invalid[1] = 5

        val result = SudokuSolver.solve(invalid)
        assertFalse(result.success)
    }
}
