package com.iway1231.novoyavorivskplus

import java.time.LocalDate

/** A finished round of the game. */
internal data class GameRecord(val score: Int, val days: Int, val level: Int, val date: LocalDate)

internal const val GAME_RECORDS_KEPT = 10

/** The best rounds on this phone, the highest score first. */
internal data class GameRecords(val list: List<GameRecord> = emptyList()) {
    val best: Int get() = list.firstOrNull()?.score ?: 0

    /** The place (from 0) of a round that gets into the table: an equal score stays below the older one. */
    fun placeOf(score: Int): Int? = list.count { it.score >= score }.takeIf { score > 0 && it < GAME_RECORDS_KEPT }

    fun with(record: GameRecord): GameRecords {
        val place = placeOf(record.score) ?: return this
        return GameRecords((list.take(place) + record + list.drop(place)).take(GAME_RECORDS_KEPT))
    }

    fun save(): String = list.joinToString(";") { "${it.score},${it.days},${it.level},${it.date}" }

    companion object {
        /** A broken line is skipped, the others are kept. */
        fun restore(text: String?): GameRecords = GameRecords(
            text.orEmpty().split(";").mapNotNull { line ->
                runCatching {
                    val (score, days, level, date) = line.split(",")
                    GameRecord(score.toInt(), days.toInt(), level.toInt(), LocalDate.parse(date))
                }.getOrNull()
            }.sortedByDescending { it.score }.take(GAME_RECORDS_KEPT)
        )
    }
}
