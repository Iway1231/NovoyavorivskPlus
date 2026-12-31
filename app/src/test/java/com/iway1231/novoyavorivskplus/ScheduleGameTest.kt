package com.iway1231.novoyavorivskplus

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleGameTest {
    private val random = Random(1)
    private fun game(shape: GameShape) = ScheduleGame.start(random).copy(piece = GamePiece(shape))

    @Test fun pieceStopsAtTheWallsAndTurnsNextToThem() {
        for (shape in GameShape.entries) for (side in listOf(-1, 1)) {
            var game = game(shape)
            repeat(4) {
                repeat(GAME_COLUMNS) { game = game.move(side) }
                val edge = if (side < 0) game.piece.blocks.minOf { it.x } else game.piece.blocks.maxOf { it.x }
                assertEquals("$shape", if (side < 0) 0 else GAME_COLUMNS - 1, edge)
                val turns = game.piece.turns
                game = game.step(random).turn()
                assertEquals("$shape", (turns + 1) % 4, game.piece.turns)
                assertTrue("$shape", game.piece.blocks.all { it.x in 0 until GAME_COLUMNS })
            }
        }
    }

    @Test fun fullRowsDisappearAndTheRestFalls() {
        val field = List(GAME_COLUMNS * GAME_ROWS) { index ->
            val x = index % GAME_COLUMNS
            when (index / GAME_COLUMNS) {
                GAME_ROWS - 3 -> GameCell.OFF.takeIf { x == 0 }
                GAME_ROWS - 2, GAME_ROWS - 1 -> GameCell.ON.takeIf { x < GAME_COLUMNS - 2 }
                else -> null
            }
        }
        var game = game(GameShape.SQUARE).copy(field = field)
        repeat(GAME_COLUMNS) { game = game.move(1) }
        val next = game.next
        game = game.drop(random)
        assertEquals(2, game.days)
        assertEquals(1 + 40, game.score)
        assertEquals(next, game.piece.shape)
        assertEquals(listOf((GAME_ROWS - 1) * GAME_COLUMNS), game.field.indices.filter { game.field[it] != null })
    }

    @Test fun stepsEndWhereTheDropWould() {
        var stepped = game(GameShape.MIDDLE)
        val dropped = stepped.drop(Random(5))
        while (stepped.placed == 0) stepped = stepped.step(Random(5))
        assertEquals(dropped, stepped)
    }

    @Test fun gameEndsWhenThereIsNoRoomAndThenStandsStill() {
        var game = ScheduleGame.start(random)
        while (!game.over) game = game.drop(random)
        assertTrue(game.placed > 5)
        assertEquals(game, game.step(random).move(1).turn().drop(random))
    }

    @Test fun everyShapeComesOnceBeforeAnyRepeats() {
        var game = ScheduleGame.start(random)
        val seen = mutableListOf(game.piece.shape)
        while (seen.size < GameShape.entries.size) {
            game = game.drop(random)
            seen += game.piece.shape
        }
        assertEquals(GameShape.entries.toSet(), seen.toSet())
    }

    @Test fun savedGameContinuesAndABrokenOneIsIgnored() {
        var game = ScheduleGame.start(random)
        repeat(12) { index ->
            assertEquals(game, ScheduleGame.restore(game.save()))
            game = game.move(index % 5 - 2).turn().drop(random)
        }
        assertFalse(game.over)
        val saved = game.save()
        for (broken in listOf(null, "", "x", saved.drop(1), saved.replace(game.next.name, "OLD"), saved.dropLast(2))) {
            if (broken != saved) assertNull(broken, ScheduleGame.restore(broken)?.takeIf { it == game })
        }
        assertNull(ScheduleGame.restore(saved.drop(1)))
    }

    @Test fun gameGetsFasterButStaysPlayable() {
        val game = ScheduleGame.start(random)
        assertTrue(game.copy(days = 8).stepMillis < game.stepMillis)
        assertEquals(100L, game.copy(days = 1000).stepMillis)
    }
}
