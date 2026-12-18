package app.spine.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import app.spine.player.playback.SoundLevels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * What moves with the music on Now playing, in the app's own colours. Aura and
 * Edge work in either layout; Ring needs the space above the title in the layout with the bar.
 */
enum class Visual(val label: String) {
    Off("Off"),
    Aura("Aura"),
    Ring("Ring"),
    Edge("Edge"),
}

/**
 * The moving part of a [Visual]. Now playing calls [behind] after its background, [over]
 * on top of everything, and shows [RingVisual] above the title. Reading [frame] while
 * drawing redraws once a frame without composing again.
 */
class VisualState internal constructor(val visual: Visual) {
    internal val ears = Ears()
    internal var frame by mutableLongStateOf(0L)

    /** The three colours it is drawn in: see [visualColours]. */
    var colours: List<Color> = listOf(Color.White, Color.White, Color.White)
        internal set

    private var seconds = 0f

    internal fun step(dt: Float) {
        seconds += dt
        ears.update(dt)
    }

    /** A colour round the cover's three, 0 to 1 and back to the first. */
    private fun colourAt(t: Float): Color {
        val at = ((t % 1f) + 1f) % 1f * 3f
        val from = at.toInt().coerceIn(0, 2)
        return lerp(colours[from], colours[(from + 1) % 3], at - from)
    }

    /** Aura: the app's colours as slow, soft light behind everything, swelling with the bass. */
    fun DrawScope.behind() {
        @Suppress("UNUSED_EXPRESSION")
        frame
        if (visual != Visual.Aura) return
        val kick = ears.glow[SoundLevels.KICK]
        val swell = 1f + 0.12f * ears.bass + 0.08f * kick
        val bright = 0.42f + 0.25f * ears.level + 0.15f * kick
        val big = size.maxDimension * 0.55f
        val paths = listOf(
            Triple(0.3f, 0.2f, 0.11f),
            Triple(0.75f, 0.45f, 0.083f),
            Triple(0.35f, 0.8f, 0.097f),
        )
        for ((index, place) in paths.withIndex()) {
            val (x, y, speed) = place
            val angle = seconds * speed * 2f * PI.toFloat() + index * 2.1f
            val centre = Offset(
                size.width * (x + 0.22f * sin(angle)),
                size.height * (y + 0.12f * cos(angle * 0.8f)),
            )
            val radius = big * swell * (0.9f + 0.1f * index)
            drawCircle(
                Brush.radialGradient(
                    listOf(colours[index].copy(alpha = bright), colours[index].copy(alpha = 0f)),
                    centre,
                    radius,
                ),
                radius,
                centre,
            )
        }
        // The words and buttons at the bottom stay easy to read.
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, Color(0xD9111113)),
                startY = size.height * 0.5f,
                endY = size.height,
            ),
        )
    }

    /** Edge: bars standing in from all four edges, the bass along the bottom, the treble at the top. */
    fun DrawScope.over() {
        @Suppress("UNUSED_EXPRESSION")
        frame
        if (visual != Visual.Edge) return
        val step = 12f * density
        val thick = 4.5f * density
        val reach = 46f * density
        val least = 4f * density
        val perimeter = 2 * (size.width + size.height)
        val bands = ears.bands
        fun value(at: Float) = bands[(at * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)]
        fun bar(start: Offset, end: Offset, along: Float) {
            drawLine(colourAt(along / perimeter), start, end, thick, StrokeCap.Round)
        }
        // Bottom: the bass, deepest in the middle.
        var x = step / 2
        while (x < size.width) {
            val from = abs(x - size.width / 2) / (size.width / 2)
            val length = least + reach * value(from * 0.28f)
            bar(Offset(x, size.height), Offset(x, size.height - length), x)
            x += step
        }
        // The sides: rising through the middle of the sound towards the top.
        var y = size.height - step
        while (y > 0f) {
            val up = 1f - y / size.height
            val length = least + reach * 0.85f * value(0.25f + 0.6f * up)
            bar(Offset(size.width, y), Offset(size.width - length, y), size.width + (size.height - y))
            bar(Offset(0f, y), Offset(length, y), perimeter - (size.height - y))
            y -= step
        }
        // Top: the treble.
        x = step / 2
        while (x < size.width) {
            val from = abs(x - size.width / 2) / (size.width / 2)
            val length = least + reach * 0.7f * value(0.85f + 0.15f * from)
            bar(Offset(x, 0f), Offset(x, length), size.width + size.height + (size.width - x))
            x += step
        }
    }

    /** Ring: bars round a disc, the bass at the bottom; the disc thumps on each kick. */
    internal fun DrawScope.ring() {
        @Suppress("UNUSED_EXPRESSION")
        frame
        val centre = Offset(size.width / 2, size.height / 2)
        val room = min(size.width, size.height) / 2
        val kick = ears.glow[SoundLevels.KICK]
        val disc = room * 0.5f * (1f + 0.08f * kick + 0.04f * ears.bass)
        val reach = room * 0.42f
        val count = 72
        val bands = ears.bands
        for (i in 0 until count) {
            // 0 at the bottom, round both sides to 1 at the top.
            val angle = i * 2f * PI.toFloat() / count
            val fromBottom = min(i, count - i) / (count / 2f)
            val value = bands[(fromBottom * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)]
            val inner = disc + 8f * density
            val length = 6f * density + reach * value
            val dx = sin(angle)
            val dy = cos(angle)
            drawLine(
                colourAt(i / count.toFloat() + seconds * 0.02f),
                Offset(centre.x + dx * inner, centre.y + dy * inner),
                Offset(centre.x + dx * (inner + length), centre.y + dy * (inner + length)),
                4.5f * density,
                StrokeCap.Round,
            )
        }
        drawCircle(
            Brush.radialGradient(
                listOf(colours[0], colours[1], colours[2]),
                Offset(centre.x - disc * 0.35f, centre.y - disc * 0.4f),
                disc * 1.8f,
            ),
            disc,
            centre,
        )
        drawCircle(Color.White.copy(alpha = 0.35f + 0.5f * kick), disc, centre, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * density))
    }
}

/** The Play colour the user chose, a lighter one, and nearly white: the visuals' colours. */
fun visualColours(play: Color): List<Color> = listOf(play, lerp(play, Color.White, 0.45f), lerp(play, Color.White, 0.85f))

/** Keeps a [VisualState] moving while Now playing shows it; null with the visual off. */
@Composable
fun rememberVisual(visual: Visual, colours: List<Color>): VisualState? {
    if (visual == Visual.Off) return null
    val state = remember(visual) { VisualState(visual) }
    state.colours = colours
    DisposableEffect(Unit) {
        SoundLevels.watch()
        onDispose { SoundLevels.unwatch() }
    }
    LaunchedEffect(state) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                state.step(dt)
                state.frame = now
            }
        }
    }
    return state
}

/** The Ring, for the space above the title. */
@Composable
fun RingVisual(state: VisualState, modifier: Modifier = Modifier) {
    Canvas(modifier) { with(state) { ring() } }
}
