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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import app.spine.player.playback.SoundLevels
import app.spine.player.ui.theme.Play
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * What can move with the music in the empty space above the title, on the Now playing
 * layout with the bar. Each one is built on the hits of the drums, so it moves on the
 * beat you hear.
 */
enum class Visual(val label: String) {
    Off("Off"),
    Pads("Pads"),
    Heartbeat("Heartbeat"),
    Lights("Lights"),
}

/**
 * The visual itself. It listens while it is on screen and only then; paused, it settles
 * and stays still.
 */
@Composable
fun SoundVisual(visual: Visual, modifier: Modifier = Modifier) {
    if (visual == Visual.Off) return
    DisposableEffect(Unit) {
        SoundLevels.watch()
        onDispose { SoundLevels.unwatch() }
    }
    val ears = remember { Ears() }
    val scene = remember(visual) {
        when (visual) {
            Visual.Pads -> PadsScene()
            Visual.Heartbeat -> HeartbeatScene()
            else -> LightsScene()
        }
    }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(scene) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                ears.update(dt)
                scene.step(ears, dt)
                frame = now
            }
        }
    }
    // A layer of its own, so a visual can fade itself out at an edge and still show the
    // user's picture behind it.
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        @Suppress("UNUSED_EXPRESSION")
        frame
        with(scene) { draw(ears, Play) }
    }
}

/**
 * What the visuals hear: how loud the song is, and each hit of the kick, the snare and the
 * hi-hats, at the moment it is heard.
 */
internal class Ears {
    private val raw = FloatArray(SoundLevels.BANDS)
    private val counts = IntArray(SoundLevels.HIT_KINDS)
    private val seen = IntArray(SoundLevels.HIT_KINDS) { Int.MIN_VALUE }
    private var top = 0.5f

    /** Overall loudness, 0 to 1, scaled to how loud the song has lately been. */
    var level = 0f
        private set

    /** The bass, 0 to 1: up at once, down gently. */
    var bass = 0f
        private set

    /** For each kind of hit: true on the frame it is heard. */
    val hit = BooleanArray(SoundLevels.HIT_KINDS)

    /** For each kind of hit: 1 when heard, fading over about a third of a second. */
    val glow = FloatArray(SoundLevels.HIT_KINDS)

    /** How many hits of each kind so far, for things that step along with them. */
    val count = IntArray(SoundLevels.HIT_KINDS)

    var seconds = 0f
        private set

    fun update(dt: Float) {
        seconds += dt
        val loud = SoundLevels.heard(raw, counts)
        top = max(max(loud, top - dt * 0.04f), 0.45f)
        val target = ((loud - (top - 0.5f)) / 0.5f).coerceIn(0f, 1f)
        level = if (target > level) target else level + (target - level) * min(1f, 4f * dt)
        var low = 0f
        for (band in 0..8) low += raw[band]
        val bassTarget = ((low / 9f - (top - 0.5f)) / 0.5f).coerceIn(0f, 1f)
        bass = if (bassTarget > bass) bassTarget else bass + (bassTarget - bass) * min(1f, 4f * dt)
        for (kind in 0 until SoundLevels.HIT_KINDS) {
            // The first reading only sets where counting starts; silence is not a hit.
            hit[kind] = seen[kind] != Int.MIN_VALUE && counts[kind] != seen[kind] && loud > 0f
            if (loud > 0f) seen[kind] = counts[kind]
            if (hit[kind]) {
                glow[kind] = 1f
                count[kind]++
            } else {
                glow[kind] = max(0f, glow[kind] - dt * if (kind == SoundLevels.HAT) 4.5f else 3f)
            }
        }
    }
}

private interface Scene {
    fun step(ears: Ears, dt: Float)
    fun DrawScope.draw(ears: Ears, play: Color)
}

/**
 * Pads: a row of four pads each for the hi-hats, the snare and the kick. Every hit lights
 * the next pad of its row, so the song plays across them like a drum machine.
 */
private class PadsScene : Scene {
    private val rows = intArrayOf(SoundLevels.HAT, SoundLevels.SNARE, SoundLevels.KICK)
    private val names = listOf("HI-HAT", "SNARE", "KICK")
    private val light = Array(3) { FloatArray(4) }
    private val paint = android.graphics.Paint().apply {
        isAntiAlias = true
        isFakeBoldText = true
        letterSpacing = 0.08f
    }

    override fun step(ears: Ears, dt: Float) {
        for ((row, kind) in rows.withIndex()) {
            val fade = dt * if (kind == SoundLevels.HAT) 4.5f else 2.8f
            for (pad in 0 until 4) light[row][pad] = max(0f, light[row][pad] - fade)
            if (ears.hit[kind]) light[row][(ears.count[kind] - 1).mod(4)] = 1f
        }
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val gap = 7f * density
        val label = 20f * density
        val side = min((size.width - 40f * density - gap * 3) / 4, (size.height - label * 3 - gap * 2) / 3)
        val left = (size.width - side * 4 - gap * 3) / 2
        val top = (size.height - (side + label) * 3 - gap * 2) / 2
        val colours = listOf(Color.White, lerp(play, Color.White, 0.45f), play)
        paint.textSize = 11f * density
        paint.color = Color(0xFF5C5C64).toArgb()
        for (row in 0 until 3) {
            val y = top + row * (side + label + gap) + label
            drawContext.canvas.nativeCanvas.drawText(names[row], left, y - 6f * density, paint)
            for (pad in 0 until 4) {
                drawRect(
                    lerp(Color(0xFF1F1F23), colours[row], light[row][pad]),
                    Offset(left + pad * (side + gap), y),
                    Size(side, side),
                )
            }
        }
    }
}

/**
 * Heartbeat: a monitor line running from right to left. Each kick is a tall spike and each
 * snare a smaller one, reaching the white dot the moment it is heard.
 */
private class HeartbeatScene : Scene {
    private class Beat(val at: Float, val height: Float)

    private val beats = ArrayDeque<Beat>()
    private var now = 0f
    private val line = Path()

    override fun step(ears: Ears, dt: Float) {
        now = ears.seconds
        if (ears.hit[SoundLevels.KICK]) beats.addLast(Beat(now, 0.55f + 0.45f * ears.level))
        if (ears.hit[SoundLevels.SNARE]) beats.addLast(Beat(now, -(0.3f + 0.2f * ears.level)))
        while (beats.isNotEmpty() && now - beats.first().at > 3f) beats.removeFirst()
    }

    /** The shape of one beat on the line, [since] seconds after it: a dip, a spike, a dip, back. */
    private fun shape(since: Float): Float = when {
        since < 0f -> 0f
        since < 0.02f -> -0.12f * since / 0.02f
        since < 0.045f -> -0.12f + 1.12f * (since - 0.02f) / 0.025f
        since < 0.075f -> 1f - 1.35f * (since - 0.045f) / 0.03f
        since < 0.11f -> -0.35f + 0.35f * (since - 0.075f) / 0.035f
        else -> 0f
    }

    private fun valueAt(time: Float): Float {
        var value = 0f
        for (beat in beats) value += shape(time - beat.at) * beat.height
        return value
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val middle = size.height / 2
        val reach = size.height * 0.42f
        val dotX = size.width * 0.85f
        val perSecond = size.width * 0.55f
        // The monitor's grid.
        val grid = Color(0xFF26262B)
        for (row in 1..5) drawLine(grid, Offset(0f, size.height * row / 6), Offset(size.width, size.height * row / 6), density)
        var x = dotX % (size.width / 6)
        while (x < size.width) {
            drawLine(grid, Offset(x, 0f), Offset(x, size.height), density)
            x += size.width / 6
        }
        line.reset()
        val step = 2f * density
        var px = 0f
        while (px <= dotX) {
            val y = middle - valueAt(now - (dotX - px) / perSecond) * reach
            if (px == 0f) line.moveTo(px, y) else line.lineTo(px, y)
            px += step
        }
        drawPath(line, play, style = Stroke(3f * density, join = StrokeJoin.Round))
        // The old end fades away to the left.
        drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), 0f, size.width * 0.3f),
            Offset.Zero,
            Size(size.width * 0.3f, size.height),
            blendMode = BlendMode.DstOut,
        )
        drawLine(Color(0xFF3A3A40), Offset(dotX, size.height * 0.04f), Offset(dotX, size.height * 0.96f), 1.5f * density)
        val kick = ears.glow[SoundLevels.KICK]
        drawCircle(
            lerp(Color.White, play, kick),
            radius = 7f * density * (1f + 1.4f * kick),
            center = Offset(dotX, middle - valueAt(now) * reach),
        )
    }
}

/**
 * Lights: stage lights swinging slowly from below. The blue ones flash on the kick, the
 * white ones on the snare.
 */
private class LightsScene : Scene {
    private val places = floatArrayOf(0.18f, 0.41f, 0.59f, 0.82f)
    private var sway = 0f
    private val beam = Path()

    override fun step(ears: Ears, dt: Float) {
        sway += dt * (0.7f + 0.5f * ears.level)
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val base = size.height
        val length = size.height * 1.1f
        for ((index, place) in places.withIndex()) {
            val blue = index % 2 == 0
            val x = size.width * place
            val glow = ears.glow[if (blue) SoundLevels.KICK else SoundLevels.SNARE]
            val strength = 0.22f + 0.78f * glow
            val tint = if (blue) play else Color.White
            val angle = 24f * sin(sway + index * 1.3f)
            beam.reset()
            beam.moveTo(x - 6f * density, base)
            beam.lineTo(x + 6f * density, base)
            beam.lineTo(x + 60f * density, base - length)
            beam.lineTo(x - 60f * density, base - length)
            beam.close()
            withTransform({ rotate(angle, Offset(x, base)) }) {
                drawPath(
                    beam,
                    Brush.verticalGradient(
                        listOf(tint.copy(alpha = 0f), tint.copy(alpha = (if (blue) 0.95f else 0.8f) * strength)),
                        startY = base - length,
                        endY = base,
                    ),
                )
            }
            drawRect(Color(0xFF3A3A40), Offset(x - 14f * density, base - 10f * density), Size(28f * density, 10f * density))
            drawRect(
                lerp(tint.copy(alpha = 0.5f), tint, glow),
                Offset(x - 8f * density, base - 14f * density),
                Size(16f * density, 5f * density),
            )
        }
    }
}
