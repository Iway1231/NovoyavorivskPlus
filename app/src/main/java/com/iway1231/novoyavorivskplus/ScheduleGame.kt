package com.iway1231.novoyavorivskplus

import kotlin.math.pow
import kotlin.random.Random

/** One cell of the outage schedule: the pieces of the game are built from them. */
internal enum class GameCell(val sign: Char) { ON('+'), OFF('-'), FIRST_HALF_OFF('<'), SECOND_HALF_OFF('>') }

internal data class Block(val x: Int, val y: Int, val cell: GameCell)

/** A piece is a short stretch of a schedule; [rows] is a square, so it can be turned. */
internal enum class GameShape(vararg rows: String) {
    LINE("....", "+>-<", "....", "...."),
    SQUARE(">-", "-<"),
    MIDDLE(".-.", "+>-", "..."),
    LEFT_CORNER("+..", ">-<", "..."),
    RIGHT_CORNER("..-", "+>-", "..."),
    STEP_UP(".-<", "+>.", "..."),
    STEP_DOWN("+>.", ".-<", "..."),
    SMALL_CORNER("+.", ">-"),
    PAIR("-<", "..");

    val size = rows.size
    private val turned: List<List<Block>> = generateSequence(
        rows.flatMapIndexed { y, row ->
            row.mapIndexedNotNull { x, sign -> GameCell.entries.find { it.sign == sign }?.let { Block(x, y, it) } }
        }
    ) { blocks -> blocks.map { it.copy(x = size - 1 - it.y, y = it.x) } }.take(4).toList()

    fun blocks(turns: Int): List<Block> = turned[turns.mod(4)]
}

internal data class GamePiece(val shape: GameShape, val turns: Int = 0, val x: Int = (GAME_COLUMNS - shape.size) / 2, val y: Int = 0) {
    val blocks: List<Block> get() = shape.blocks(turns).map { it.copy(x = it.x + x, y = it.y + y) }
}

/** Two hours in a column, so a full row is a day. */
internal const val GAME_COLUMNS = 12
internal const val GAME_ROWS = 18
internal const val GAME_DAYS_PER_LEVEL = 5

/** The whole game without Android: every move returns a new state. */
internal data class ScheduleGame(
    val field: List<GameCell?>,
    val piece: GamePiece,
    val next: GameShape,
    /** Shapes left before all of them come again, so none is missing for long. */
    val bag: List<GameShape>,
    val score: Int = 0,
    val days: Int = 0,
    val placed: Int = 0,
    val over: Boolean = false
) {
    /** Each level is faster and gives more points for a day. */
    val level: Int get() = days / GAME_DAYS_PER_LEVEL + 1
    val stepMillis: Long get() = (800 * 0.82.pow(level - 1)).toLong().coerceAtLeast(100)

    /** Where the piece lands if it is dropped now. */
    val landing: GamePiece get() {
        var target = piece
        while (fits(target.copy(y = target.y + 1))) target = target.copy(y = target.y + 1)
        return target
    }

    private fun fits(piece: GamePiece) = piece.blocks.all {
        it.x in 0 until GAME_COLUMNS && it.y in 0 until GAME_ROWS && field[it.y * GAME_COLUMNS + it.x] == null
    }

    fun move(dx: Int): ScheduleGame = piece.copy(x = piece.x + dx).let { if (!over && fits(it)) copy(piece = it) else this }

    /** Next to a wall or another piece the turned one is shifted to a free place. */
    fun turn(): ScheduleGame {
        if (over) return this
        val turned = piece.copy(turns = (piece.turns + 1) % 4)
        val shifts = listOf(0 to 0, -1 to 0, 1 to 0, 0 to -1, -2 to 0, 2 to 0)
        val free = shifts.map { (dx, dy) -> turned.copy(x = turned.x + dx, y = turned.y + dy) }.firstOrNull(::fits)
        return if (free != null) copy(piece = free) else this
    }

    /** One row down, or the piece stays where it is and the next one comes. */
    fun step(random: Random = Random): ScheduleGame {
        if (over) return this
        val lower = piece.copy(y = piece.y + 1)
        return if (fits(lower)) copy(piece = lower) else place(random)
    }

    fun drop(random: Random = Random): ScheduleGame = if (over) this else copy(piece = landing).place(random)

    private fun place(random: Random): ScheduleGame {
        val filled = field.toMutableList()
        piece.blocks.forEach { filled[it.y * GAME_COLUMNS + it.x] = it.cell }
        val left = filled.chunked(GAME_COLUMNS).filter { row -> row.any { it == null } }
        val cleared = GAME_ROWS - left.size
        val (shape, rest) = draw(bag, random)
        val placedState = copy(
            field = List(cleared * GAME_COLUMNS) { null } + left.flatten(),
            piece = GamePiece(next),
            next = shape,
            bag = rest,
            score = score + 1 + cleared * cleared * 10 * level,
            days = days + cleared,
            placed = placed + 1
        )
        return placedState.copy(over = !placedState.fits(placedState.piece))
    }

    fun save(): String = listOf(
        field.joinToString("") { (it?.sign ?: '.').toString() },
        listOf(piece.shape.name, piece.turns, piece.x, piece.y).joinToString(","),
        next.name, bag.joinToString(",") { it.name }, score, days, placed
    ).joinToString(";")

    companion object {
        fun start(random: Random = Random): ScheduleGame {
            val (first, bag) = draw(emptyList(), random)
            val (next, rest) = draw(bag, random)
            return ScheduleGame(List(GAME_COLUMNS * GAME_ROWS) { null }, GamePiece(first), next, rest)
        }

        /** Null when there is nothing saved or it cannot be continued. */
        fun restore(text: String?): ScheduleGame? = runCatching {
            val parts = text!!.split(";")
            val (shape, turns, x, y) = parts[1].split(",")
            ScheduleGame(
                field = parts[0].map { sign -> if (sign == '.') null else GameCell.entries.first { it.sign == sign } },
                piece = GamePiece(GameShape.valueOf(shape), turns.toInt(), x.toInt(), y.toInt()),
                next = GameShape.valueOf(parts[2]),
                bag = parts[3].split(",").filter { it.isNotEmpty() }.map(GameShape::valueOf),
                score = parts[4].toInt(), days = parts[5].toInt(), placed = parts[6].toInt()
            ).takeIf { it.field.size == GAME_COLUMNS * GAME_ROWS && it.fits(it.piece) }
        }.getOrNull()

        private fun draw(bag: List<GameShape>, random: Random): Pair<GameShape, List<GameShape>> {
            val full = bag.ifEmpty { GameShape.entries.shuffled(random) }
            return full.first() to full.drop(1)
        }
    }
}
