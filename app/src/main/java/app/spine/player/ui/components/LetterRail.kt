package app.spine.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.spine.player.ui.theme.Barlow
import app.spine.player.ui.theme.BarlowCondensed
import app.spine.player.ui.theme.GhostLine
import app.spine.player.ui.theme.PaperText
import app.spine.player.ui.theme.Play
import kotlin.math.min
import kotlin.math.roundToInt

/** Names that start with a digit or a sign: they come before A. */
private const val SIGN_MARK = '#'

/** Names in a script other than A to Z: the phone's index files them after Z. */
private const val OTHER_MARK = '•'

/** The mark on the rail that a name belongs under. */
private fun railMark(name: String): Char {
    val first = name.firstOrNull() ?: return SIGN_MARK
    val upper = first.uppercaseChar()
    return when {
        upper in 'A'..'Z' -> upper
        first.isLetter() -> OTHER_MARK
        else -> SIGN_MARK
    }
}

/**
 * Where each mark of the rail starts in a list of names that is already in order.
 *
 * The rail always shows # and A to Z, so its letters stay in the same places from one
 * library to the next; the mark for other scripts is only added when the list has any.
 */
class RailIndex(names: List<String>) {
    private val firstAt: Map<Char, Int> = buildMap {
        names.forEachIndexed { index, name -> putIfAbsent(railMark(name), index) }
    }

    val marks: List<Char> = buildList {
        add(SIGN_MARK)
        addAll('A'..'Z')
        if (OTHER_MARK in firstAt) add(OTHER_MARK)
    }

    /** False for a letter no name starts with: it is shown pale. */
    fun has(mark: Char): Boolean = mark in firstAt

    /**
     * The place in the list to jump to for the mark at [position] on the rail: the first
     * name under it, or, for a letter with no names, the first under a later letter (and
     * failing that, the last one before it), so sliding over an empty letter still lands
     * where that letter would be.
     */
    fun jumpFor(position: Int): Int {
        for (later in position until marks.size) firstAt[marks[later]]?.let { return it }
        for (earlier in position - 1 downTo 0) firstAt[marks[earlier]]?.let { return it }
        return 0
    }
}

/** The strip of the screen's right edge the letters are drawn in: the list's own margin. */
private val RailWidth = 20.dp

/** How wide the rail is to the finger, which is wider than it looks. */
private val TouchWidth = 30.dp

private val BubbleSize = 72.dp

/**
 * A rail of letters down the right edge of a long list. Put a finger on it, or slide along
 * it, and the list jumps to the names that start with the letter under the finger, which
 * stands large in a block of the play colour beside the rail for as long as the finger is
 * down. Letters no name starts with are pale.
 *
 * It lies over the list in the same [Box], along its right margin.
 */
@Composable
fun BoxScope.LetterRail(index: RailIndex, onJump: (place: Int) -> Unit) {
    val current by rememberUpdatedState(index)
    val jump by rememberUpdatedState(onJump)
    val feel = rememberFeel()
    val measurer = rememberTextMeasurer(cacheSize = 64)

    // The mark under the finger, as its place on the rail; -1 while no finger is down.
    var active by remember { mutableIntStateOf(-1) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var railHeight by remember { mutableStateOf(0) }

    val ink = PaperText
    val pale = GhostLine
    val play = Play

    Box(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .width(TouchWidth)
            .fillMaxHeight()
            .onSizeChanged { railHeight = it.height }
            .semantics { contentDescription = "Letters. Slide along them to jump through the list." }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun moveTo(y: Float) {
                        val count = current.marks.size
                        val position = (y / size.height * count).toInt().coerceIn(0, count - 1)
                        fingerY = y.coerceIn(0f, size.height.toFloat())
                        if (position != active) {
                            active = position
                            feel.tick()
                            jump(current.jumpFor(position))
                        }
                    }
                    try {
                        moveTo(down.position.y)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            moveTo(change.position.y)
                        }
                    } finally {
                        active = -1
                    }
                }
            }
            .drawBehind {
                val marks = current.marks
                val slot = size.height / marks.size
                // The letters keep their size whatever the phone's text size: the rail has
                // the room it has. On a short screen they shrink to stay apart.
                val letter = min(11.dp.toPx(), slot * 0.74f)
                val rail = RailWidth.toPx()
                val middle = size.width - rail / 2
                marks.forEachIndexed { position, mark ->
                    val centre = slot * (position + 0.5f)
                    val isActive = position == active
                    if (isActive) {
                        val side = min(rail, slot.coerceAtLeast(14.dp.toPx()))
                        drawRect(play, Offset(middle - side / 2, centre - side / 2), Size(side, side))
                    }
                    val drawn = measurer.measure(
                        text = mark.toString(),
                        style = TextStyle(
                            color = when {
                                isActive -> Color.White
                                current.has(mark) -> ink
                                else -> pale
                            },
                            fontFamily = Barlow,
                            fontSize = letter.toSp(),
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                    drawText(drawn, topLeft = Offset(middle - drawn.size.width / 2f, centre - drawn.size.height / 2f))
                }
            },
    )

    if (active >= 0) {
        val mark = index.marks.getOrNull(active) ?: return
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    val size = BubbleSize.roundToPx()
                    IntOffset(
                        x = -(RailWidth + 8.dp).roundToPx(),
                        // Level with the finger, and never off the ends of the list.
                        y = (fingerY - size / 2f).roundToInt().coerceIn(0, (railHeight - size).coerceAtLeast(0)),
                    )
                }
                .size(BubbleSize)
                .background(Play),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = mark.toString(),
                color = Color.White,
                fontFamily = BarlowCondensed,
                fontSize = with(density) { 52.dp.toSp() },
                lineHeight = with(density) { 52.dp.toSp() },
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
