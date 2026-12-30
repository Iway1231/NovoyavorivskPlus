package com.iway1231.novoyavorivskplus

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

internal const val PREF_GAME_BEST = "game_best"
internal const val PREF_GAME_SAVED = "game_saved"

private val LightColor = Color(0xFFFFB42B)
private val OnLightColor = Color(0xFF44351D)
private val OffColor = Color(0xFF66758C)
private val OnOffColor = Color.White

private const val TAPS_TO_OPEN = 5
private const val LONGEST_TAP_PAUSE_MS = 1_000L

/** The game is a surprise: it opens after five quick taps and nothing on the screen tells about it. */
internal fun Modifier.opensGame(onOpen: () -> Unit): Modifier = composed {
    val open by rememberUpdatedState(onOpen)
    pointerInput(Unit) {
        var taps = 0
        var last = 0L
        detectTapGestures {
            val now = SystemClock.uptimeMillis()
            taps = if (now - last <= LONGEST_TAP_PAUSE_MS) taps + 1 else 1
            last = now
            if (taps == TAPS_TO_OPEN) {
                taps = 0
                open()
            }
        }
    }
}

/** The hidden game: pieces of the outage schedule fall, a full row is a planned day. */
@Composable
internal fun ScheduleGameScreen(preferences: SharedPreferences, onBack: () -> Unit) {
    var game by remember { mutableStateOf(ScheduleGame.restore(preferences.getString(PREF_GAME_SAVED, null)) ?: ScheduleGame.start()) }
    var best by remember { mutableStateOf(preferences.getInt(PREF_GAME_BEST, 0)) }
    var playing by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    fun play(action: ScheduleGame.() -> ScheduleGame) {
        if (!playing) return
        val before = game
        game = before.action()
        if (game.days > before.days) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (game.score > best) best = game.score
        if (game.over) playing = false
    }

    BackHandler(onBack = onBack)
    // A game that is left, by the back button or for another app, waits here for the next time.
    LifecycleResumeEffect(preferences) {
        onPauseOrDispose {
            playing = false
            preferences.edit().putInt(PREF_GAME_BEST, best).apply {
                if (game.over) remove(PREF_GAME_SAVED) else putString(PREF_GAME_SAVED, game.save())
            }.apply()
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            delay(game.stepMillis)
            play { step() }
        }
    }

    val board: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, contentAlignment = Alignment.Center) {
            GameBoard(game, playing, ::play)
            if (!playing) GamePanel(game) {
                if (game.over) game = ScheduleGame.start()
                playing = true
            }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BackArrowButton(onBack, Modifier.padding(end = 18.dp))
            Text(stringResource(R.string.game_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            if (playing) GameButton(R.drawable.ic_pause, stringResource(R.string.game_pause), Modifier.size(48.dp)) { playing = false }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    board(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        GameNumbers(game, best)
                        GameControls(game.placed, ::play)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GameNumbers(game, best)
                    board(Modifier.weight(1f).fillMaxWidth())
                    GameControls(game.placed, ::play)
                }
            }
        }
    }
}

@Composable
private fun GameNumbers(game: ScheduleGame, best: Int) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(R.string.game_score to game.score, R.string.game_best to best, R.string.game_days to game.days).forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            }
        }
        val nextLabel = stringResource(R.string.game_next)
        Canvas(Modifier.size(60.dp, 32.dp).semantics { contentDescription = nextLabel }) {
            val blocks = game.next.blocks(0)
            val cell = size.width / 4
            val left = (size.width - cell * (blocks.maxOf { it.x } - blocks.minOf { it.x } + 1)) / 2 - cell * blocks.minOf { it.x }
            val top = (size.height - cell * (blocks.maxOf { it.y } - blocks.minOf { it.y } + 1)) / 2 - cell * blocks.minOf { it.y }
            blocks.forEach { drawCell(it.cell, Offset(left + it.x * cell, top + it.y * cell), cell) }
        }
    }
}

@Composable
private fun GameBoard(game: ScheduleGame, playing: Boolean, play: (ScheduleGame.() -> ScheduleGame) -> Unit) {
    val current by rememberUpdatedState(game)
    val empty = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.surfaceVariant
    val landingColor = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val hoursHeight = 16.dp
        val cellSize: Dp = min(maxWidth / GAME_COLUMNS, (maxHeight - hoursHeight) / GAME_ROWS)
        Column {
            // The head of a schedule table: the hour each column starts with.
            Row(Modifier.width(cellSize * GAME_COLUMNS).height(hoursHeight)) {
                repeat(GAME_COLUMNS) { column ->
                    Text(
                        "%02d".format(column * 2), Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                        fontSize = with(LocalDensity.current) { min(cellSize * 0.5f, 11.dp).toSp() },
                        lineHeight = with(LocalDensity.current) { hoursHeight.toSp() },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Canvas(
                Modifier.size(cellSize * GAME_COLUMNS, cellSize * GAME_ROWS)
                    .pointerInput(playing) { if (playing) detectTapGestures { play { turn() } } }
                    .pointerInput(playing) {
                        if (!playing) return@pointerInput
                        var moved = Offset.Zero
                        var piece = 0
                        val cell = size.width.toFloat() / GAME_COLUMNS
                        detectDragGestures(onDragStart = { moved = Offset.Zero; piece = current.placed }) { change, amount ->
                            change.consume()
                            moved += amount
                            // The finger that brought a piece down must not carry the next one.
                            while (moved.x >= cell && piece == current.placed) { moved -= Offset(cell, 0f); play { move(1) } }
                            while (moved.x <= -cell && piece == current.placed) { moved += Offset(cell, 0f); play { move(-1) } }
                            if (moved.y >= cell && piece == current.placed) { moved -= Offset(0f, cell); play { step() } }
                            if (moved.y < 0f) moved = moved.copy(y = 0f)
                        }
                    }
            ) {
                val cell = size.width / GAME_COLUMNS
                fun at(x: Int, y: Int) = Offset(x * cell, y * cell)
                drawRect(line)
                game.field.forEachIndexed { index, filled ->
                    val place = at(index % GAME_COLUMNS, index / GAME_COLUMNS)
                    if (filled != null) drawCell(filled, place, cell)
                    else drawRect(empty, place + Offset(1f, 1f), Size(cell - 2f, cell - 2f))
                }
                if (!game.over) {
                    game.landing.blocks.forEach {
                        val gap = cell * 0.12f
                        drawRoundRect(landingColor, at(it.x, it.y) + Offset(gap, gap), Size(cell - 2 * gap, cell - 2 * gap), CornerRadius(cell * 0.15f), Stroke(cell * 0.06f))
                    }
                    game.piece.blocks.forEach { drawCell(it.cell, at(it.x, it.y), cell) }
                }
            }
        }
    }
}

/** A cell as schedules draw it: with power, without it, or without it for one half of the hour. */
private fun DrawScope.drawCell(kind: GameCell, place: Offset, cell: Float) {
    val gap = cell * 0.04f
    val topLeft = place + Offset(gap, gap)
    val side = Size(cell - 2 * gap, cell - 2 * gap)
    val radius = CornerRadius(cell * 0.18f)
    fun offPart(left: Float, right: Float) = clipRect(place.x + cell * left, place.y, place.x + cell * right, place.y + cell) {
        drawRoundRect(OffColor, topLeft, side, radius)
    }
    if (kind != GameCell.OFF) drawRoundRect(LightColor, topLeft, side, radius)
    when (kind) {
        GameCell.ON -> Unit
        GameCell.OFF -> offPart(0f, 1f)
        GameCell.FIRST_HALF_OFF -> offPart(0f, 0.5f)
        GameCell.SECOND_HALF_OFF -> offPart(0.5f, 1f)
    }
    if (kind != GameCell.ON && kind != GameCell.OFF) return
    val color = if (kind == GameCell.ON) OnLightColor else OnOffColor
    val bolt = Path().apply {
        listOf(0.57f to 0.18f, 0.28f to 0.56f, 0.47f to 0.56f, 0.42f to 0.82f, 0.72f to 0.43f, 0.53f to 0.43f).forEachIndexed { index, (x, y) ->
            if (index == 0) moveTo(place.x + x * cell, place.y + y * cell) else lineTo(place.x + x * cell, place.y + y * cell)
        }
        close()
    }
    drawPath(bolt, color)
    if (kind == GameCell.OFF) {
        val from = place + Offset(cell * 0.24f, cell * 0.24f)
        val to = place + Offset(cell * 0.76f, cell * 0.76f)
        drawLine(OffColor, from, to, cell * 0.2f)
        drawLine(color, from, to, cell * 0.07f, StrokeCap.Round)
    }
}

@Composable
private fun GamePanel(game: ScheduleGame, onPlay: () -> Unit) {
    val title: Int
    val text: String
    val action: Int
    when {
        game.over -> {
            title = R.string.game_over
            text = stringResource(R.string.game_result, game.score, game.days)
            action = R.string.game_again
        }
        game.placed == 0 -> {
            title = R.string.game_title
            text = stringResource(R.string.game_rules)
            action = R.string.game_start
        }
        else -> {
            title = R.string.game_paused
            text = stringResource(R.string.game_rules)
            action = R.string.game_continue
        }
    }
    Column(
        Modifier.padding(12.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f), RoundedCornerShape(20.dp))
            .verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onPlay) { Text(stringResource(action)) }
    }
}

@Composable
private fun GameControls(placed: Int, play: (ScheduleGame.() -> ScheduleGame) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val key = Modifier.weight(1f).height(56.dp)
        GameButton(R.drawable.ic_back, stringResource(R.string.game_left), key, placed) { play { move(-1) } }
        GameButton(R.drawable.ic_back, stringResource(R.string.game_right), key, placed, mirrored = true) { play { move(1) } }
        GameButton(R.drawable.ic_refresh, stringResource(R.string.game_turn), key) { play { turn() } }
        GameButton(R.drawable.ic_chevron_down, stringResource(R.string.game_down), key, placed) { play { step() } }
        GameButton(R.drawable.ic_to_bottom, stringResource(R.string.game_drop), key) { play { drop() } }
    }
}

/** Acts at the touch, not at the release. With [repeatFor] it repeats while held, until that value changes. */
@Composable
private fun GameButton(icon: Int, label: String, modifier: Modifier, repeatFor: Int? = null, mirrored: Boolean = false, onPress: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    val piece by rememberUpdatedState(repeatFor)
    Box(
        modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .semantics { contentDescription = label; role = Role.Button; onClick { press(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    val held = piece
                    press()
                    var wait = 260L
                    while (true) {
                        try {
                            withTimeout(wait) { waitForUpOrCancellation() }
                            break
                        } catch (_: PointerEventTimeoutCancellationException) {
                            if (held != null && held == piece) press()
                            wait = 60L
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AppIcon(icon, MaterialTheme.colorScheme.onSurface, 26.dp, modifier = Modifier.graphicsLayer { if (mirrored) scaleX = -1f })
    }
}
