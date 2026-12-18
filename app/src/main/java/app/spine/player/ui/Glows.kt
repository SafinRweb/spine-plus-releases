package app.spine.player.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import app.spine.player.playback.SoundLevels
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * A glow round the whole of Now playing that moves with the song, in either layout and
 * with or without a visual. Each is its own shape and colour.
 */
enum class ScreenGlow(val label: String) {
    Off("Off"),
    Bottom("Bottom"),
    Corners("Corners"),
    Shockwave("Shockwave"),
    Wash("Wash"),
}

private val Pink = Color(0xFFFF4FA3)
private val Green = Color(0xFF2EE6C5)
private val Orange = Color(0xFFFF7A3D)
private val Purple = Color(0xFF7B3DFF)

/**
 * The moving part of a [ScreenGlow]. Now playing draws [under] after its background and
 * [over] on top of everything; reading [frame] in them redraws only, once a frame.
 */
class ScreenGlowState internal constructor(private val glow: ScreenGlow) {
    internal val ears = Ears()
    internal var frame by mutableLongStateOf(0L)

    private var seconds = 0f

    // Corners: the hi-hats take the two top corners in turn.
    private val hatCorner = FloatArray(2)

    // Shockwave: rings on their way out, as when each began and which colour.
    private val rings = ArrayDeque<Pair<Float, Boolean>>()

    // Wash: how far round the colours the song has drifted.
    private var drift = 0f

    internal fun step(dt: Float) {
        seconds += dt
        ears.update(dt)
        when (glow) {
            ScreenGlow.Corners -> {
                for (corner in 0..1) hatCorner[corner] = max(0f, hatCorner[corner] - dt * 4.5f)
                if (ears.hit[SoundLevels.HAT]) hatCorner[ears.count[SoundLevels.HAT] % 2] = 1f
            }
            ScreenGlow.Shockwave -> {
                if (ears.hit[SoundLevels.KICK]) rings.addLast(seconds to (ears.count[SoundLevels.KICK] % 2 == 0))
                while (rings.isNotEmpty() && seconds - rings.first().first > RING_SECONDS) rings.removeFirst()
            }
            ScreenGlow.Wash -> drift += dt * (0.025f + 0.08f * ears.level)
            else -> Unit
        }
    }

    /** What goes behind the words and buttons. */
    fun DrawScope.under(play: Color) {
        @Suppress("UNUSED_EXPRESSION")
        frame
        if (glow != ScreenGlow.Wash) return
        val colours = listOf(Purple, Pink, Orange, Green)
        val at = drift % colours.size
        val colour = lerp(colours[at.toInt()], colours[(at.toInt() + 1) % colours.size], at - at.toInt())
        val centre = Offset(size.width / 2, size.height * 0.2f)
        drawRect(Brush.radialGradient(listOf(colour.copy(alpha = 0.5f), colour.copy(alpha = 0f)), centre, size.height * 0.75f))
        val beat = ears.glow[SoundLevels.KICK]
        if (beat > 0f) {
            drawRect(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f * beat), Color.Transparent), Offset(size.width / 2, size.height * 0.25f), size.height * 0.55f),
            )
        }
    }

    /** What goes over everything; light enough to read through. */
    fun DrawScope.over(play: Color) {
        @Suppress("UNUSED_EXPRESSION")
        frame
        when (glow) {
            ScreenGlow.Bottom -> bottom(play)
            ScreenGlow.Corners -> corners(play)
            ScreenGlow.Shockwave -> shockwave()
            else -> Unit
        }
    }

    /** A glow rising from the bottom edge as high as the bass, its top rippling with the notes. */
    private fun DrawScope.bottom(play: Color) {
        val kick = ears.glow[SoundLevels.KICK]
        val tall = size.height * (0.1f + 0.16f * ears.bass + 0.07f * kick)
        val top = size.height - tall
        drawRect(
            Brush.verticalGradient(
                0f to play.copy(alpha = 0f),
                0.65f to play.copy(alpha = 0.35f + 0.25f * kick),
                1f to play.copy(alpha = 0.9f),
                startY = top,
                endY = size.height,
            ),
            Offset(0f, top),
            Size(size.width, tall),
        )
        val ripple = Path()
        val edge = size.height - 14f * density - 18f * density * ears.bass
        val reach = (6f + 10f * ears.level) * density
        ripple.moveTo(0f, size.height)
        var x = 0f
        while (x <= size.width) {
            ripple.lineTo(x, edge + reach * sin(x / size.width * 9f + seconds * 3f) * sin(x / size.width * 3.3f - seconds * 1.7f))
            x += 6f * density
        }
        ripple.lineTo(size.width, size.height)
        ripple.close()
        drawPath(ripple, play.copy(alpha = 0.9f))
    }

    /** Each corner blooms for its own drum: the kick, the snare, and the hi-hats taking turns at the top. */
    private fun DrawScope.corners(play: Color) {
        fun bloom(corner: Offset, colour: Color, strength: Float, big: Float) {
            val radius = size.width * big * (0.75f + 0.4f * strength)
            drawCircle(
                Brush.radialGradient(listOf(colour.copy(alpha = 0.15f + 0.85f * strength), colour.copy(alpha = 0f)), corner, radius),
                radius,
                corner,
            )
        }
        bloom(Offset(0f, size.height), play, ears.glow[SoundLevels.KICK], 0.8f)
        bloom(Offset(size.width, size.height), Pink, ears.glow[SoundLevels.SNARE], 0.8f)
        bloom(Offset(0f, 0f), Green, hatCorner[0] * 0.8f, 0.6f)
        bloom(Offset(size.width, 0f), Green, hatCorner[1] * 0.8f, 0.6f)
    }

    /** Every kick sends a ring out from the middle across the whole screen, fading as it goes. */
    private fun DrawScope.shockwave() {
        val centre = Offset(size.width / 2, size.height * 0.36f)
        val farthest = hypot(size.width, size.height)
        for ((began, orange) in rings) {
            val progress = ((seconds - began) / RING_SECONDS).coerceIn(0f, 1f)
            val eased = 1f - (1f - progress) * (1f - progress) * (1f - progress)
            drawCircle(
                color = (if (orange) Orange else Color.White).copy(alpha = 0.95f * (1f - progress)),
                radius = farthest * (0.03f + 0.97f * eased),
                center = centre,
                style = Stroke(width = (26f * (1f - progress) + 1f) * density),
            )
        }
    }

    private companion object {
        const val RING_SECONDS = 1f
    }
}

/** Keeps a [ScreenGlowState] moving while Now playing shows it; null with the glow off. */
@Composable
fun rememberScreenGlow(glow: ScreenGlow): ScreenGlowState? {
    if (glow == ScreenGlow.Off) return null
    val state = remember(glow) { ScreenGlowState(glow) }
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
