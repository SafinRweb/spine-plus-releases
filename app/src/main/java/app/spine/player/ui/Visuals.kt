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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import app.spine.player.playback.SoundLevels
import app.spine.player.ui.theme.Play
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * What can move with the music in the empty space above the title, on the Now playing
 * layout with the bar. Each is its own kind of picture.
 */
enum class Visual(val label: String) {
    Off("Off"),
    Ridges("Ridges"),
    Sand("Sand"),
    Ribbon("Ribbon"),
    Mirror("Mirror"),
    Flow("Flow"),
    Smoke("Smoke"),
}

/**
 * The visual itself. It listens while it is on screen and only then; with nothing
 * playing it settles down and stays still.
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
            Visual.Ridges -> RidgesScene()
            Visual.Sand -> SandScene()
            Visual.Ribbon -> RibbonScene()
            Visual.Mirror -> MirrorScene()
            Visual.Flow -> FlowScene()
            else -> SmokeScene()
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
    // Drawn in a layer of its own, so Ridges can wipe out the lines behind each new one
    // and still show the user's picture through the gaps.
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        @Suppress("UNUSED_EXPRESSION")
        frame
        with(scene) { draw(ears, Play) }
    }
}

/** What the visuals hear, smoothed and scaled to how loud the song has lately been. */
private class Ears {
    private val raw = FloatArray(SoundLevels.BANDS)
    private val beatCount = IntArray(1)
    private var lastBeat = Int.MIN_VALUE
    private var top = 0.5f

    /** Each band, 0 to 1: up quickly, down gently. */
    val bands = FloatArray(SoundLevels.BANDS)
    var level = 0f
        private set

    /** 1 on a beat, fading over a quarter of a second. */
    var beat = 0f
        private set
    var seconds = 0f
        private set

    fun update(dt: Float) {
        seconds += dt
        val loud = SoundLevels.heard(raw, beatCount)
        // The loudest band lately sets the scale, so a quiet song moves as much as a loud one.
        val peak = raw.max()
        top = max(max(peak, top - dt * 0.04f), 0.45f)
        val floor = top - 0.55f
        for (band in bands.indices) {
            val target = ((raw[band] - floor) / 0.55f).coerceIn(0f, 1f)
            val speed = if (target > bands[band]) 22f else 5f
            bands[band] += (target - bands[band]) * min(1f, speed * dt)
        }
        val levelTarget = ((loud - floor) / 0.55f).coerceIn(0f, 1f)
        level += (levelTarget - level) * min(1f, (if (levelTarget > level) 14f else 3f) * dt)
        if (beatCount[0] != lastBeat) {
            if (lastBeat != Int.MIN_VALUE && loud > 0f) beat = 1f
            lastBeat = beatCount[0]
        }
        beat = max(0f, beat - dt * 4f)
    }

    /** The average of bands [from] to [to], both included. */
    fun range(from: Int, to: Int): Float {
        var sum = 0f
        for (band in from..to) sum += bands[band]
        return sum / (to - from + 1)
    }

    val bass get() = range(0, 4)
}

private interface Scene {
    fun step(ears: Ears, dt: Float)
    fun DrawScope.draw(ears: Ears, play: Color)
}

/**
 * Ridges: each line is one moment of the song, its peaks where that moment was loud. A
 * new line comes in at the front several times a second and the older ones move back.
 */
private class RidgesScene : Scene {
    private val points = 72
    private val keep = 18
    private val every = 0.075f
    private val lines = ArrayDeque<FloatArray>()
    private var sincePush = 0f
    private val random = Random(7)
    private val path = Path()
    private val under = Path()

    override fun step(ears: Ears, dt: Float) {
        sincePush += dt
        while (sincePush >= every) {
            sincePush -= every
            lines.addLast(snapshot(ears))
            if (lines.size > keep) lines.removeFirst()
        }
    }

    private fun snapshot(ears: Ears): FloatArray {
        val wobble = FloatArray(points) { 0.85f + random.nextFloat() * 0.3f }
        return FloatArray(points) { point ->
            val u = point / (points - 1f) * 2f - 1f
            // The bass in the middle, the highs out to the sides, all fading at the edges.
            val band = (abs(u) * (SoundLevels.BANDS - 1)).toInt().coerceIn(0, SoundLevels.BANDS - 1)
            val edge = exp(-(u / 0.5f) * (u / 0.5f))
            ears.bands[band] * edge * wobble[point]
        }
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val gap = size.height * 0.8f / keep
        val rise = gap * 4.2f
        val left = size.width * 0.04f
        val span = size.width * 0.92f
        val moved = sincePush / every
        val count = lines.size
        lines.forEachIndexed { index, heights ->
            val fromFront = count - 1 - index
            val base = size.height - gap * 0.6f - (fromFront + moved) * gap
            path.reset()
            for (point in 0 until points) {
                val x = left + span * point / (points - 1f)
                val y = base - heights[point] * rise
                if (point == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            // What stands in front hides what is behind it.
            under.reset()
            under.addPath(path)
            under.lineTo(left + span, base + gap * 6)
            under.lineTo(left, base + gap * 6)
            under.close()
            drawPath(under, Color.Black, blendMode = BlendMode.Clear)
            val newest = index == count - 1
            drawPath(
                path,
                if (newest) play else Color.White.copy(alpha = 0.25f + 0.6f * index / keep),
                style = Stroke(width = (if (newest) 2.5f else 1.5f) * density, join = StrokeJoin.Round),
            )
        }
    }
}

/**
 * Sand: grains on a plate settle along the still lines of the pattern the sound makes.
 * When the notes change, they are shaken loose and settle into a new pattern.
 */
private class SandScene : Scene {
    private val count = 1800
    private val random = Random(3)
    private val x = FloatArray(count) { random.nextFloat() }
    private val y = FloatArray(count) { random.nextFloat() }
    private val modes = listOf(1 to 2, 1 to 3, 2 to 3, 1 to 4, 3 to 4, 2 to 5, 3 to 5, 1 to 6, 4 to 5, 3 to 7)
    private var mode = 4
    private var held = 0f
    private val settledPoints = FloatArray(count * 2)
    private val loosePoints = FloatArray(count * 2)
    private val paint = android.graphics.Paint().apply { strokeCap = android.graphics.Paint.Cap.SQUARE }

    override fun step(ears: Ears, dt: Float) {
        held += dt
        // Which group of notes is loudest picks the pattern; it changes on a beat.
        val groups = modes.size
        var best = 0
        var bestLevel = -1f
        for (group in 0 until groups) {
            val from = 4 + group * 2
            val level = ears.range(from, from + 1)
            if (level > bestLevel) {
                bestLevel = level
                best = group
            }
        }
        if (best != mode && ears.level > 0.15f && held > 1.6f && (ears.beat > 0.9f || held > 5f)) {
            mode = best
            held = 0f
        }
        val (n, m) = modes[mode]
        val pn = (PI * n).toFloat()
        val pm = (PI * m).toFloat()
        val shake = 0.0008f + ears.level * 0.004f + ears.beat * 0.012f + (if (held < 0.4f) 0.02f else 0f)
        for (i in 0 until count) {
            val cnx = cos(pn * x[i]); val cny = cos(pn * y[i])
            val cmx = cos(pm * x[i]); val cmy = cos(pm * y[i])
            val f = cnx * cmy - cmx * cny
            val gx = -pn * sin(pn * x[i]) * cmy + pm * sin(pm * x[i]) * cny
            val gy = -pm * cnx * sin(pm * y[i]) + pn * cmx * sin(pn * y[i])
            val g2 = gx * gx + gy * gy + 0.5f
            val pull = min(1f, 6f * dt)
            x[i] = bounce(x[i] - f * gx / g2 * pull + (random.nextFloat() - 0.5f) * shake)
            y[i] = bounce(y[i] - f * gy / g2 * pull + (random.nextFloat() - 0.5f) * shake)
        }
    }

    private fun bounce(v: Float) = when {
        v < 0f -> -v
        v > 1f -> 2f - v
        else -> v
    }.coerceIn(0f, 1f)

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val side = min(size.width, size.height) * 0.94f
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2
        drawRect(Color(0xFF18181C), Offset(left, top), Size(side, side))
        val (n, m) = modes[mode]
        val pn = (PI * n).toFloat()
        val pm = (PI * m).toFloat()
        var settled = 0
        var loose = 0
        for (i in 0 until count) {
            val f = cos(pn * x[i]) * cos(pm * y[i]) - cos(pm * x[i]) * cos(pn * y[i])
            val px = left + x[i] * side
            val py = top + y[i] * side
            if (abs(f) < 0.12f) {
                settledPoints[settled++] = px; settledPoints[settled++] = py
            } else {
                loosePoints[loose++] = px; loosePoints[loose++] = py
            }
        }
        val canvas = drawContext.canvas.nativeCanvas
        paint.strokeWidth = 1.6f * density
        paint.color = Color.White.copy(alpha = 0.9f).toArgb()
        canvas.drawPoints(settledPoints, 0, settled, paint)
        paint.color = play.copy(alpha = 0.85f).toArgb()
        canvas.drawPoints(loosePoints, 0, loose, paint)
    }
}

/** Ribbon: one wide ribbon twisting across the screen, turning on the beat and bending with the bass. */
private class RibbonScene : Scene {
    private var twist = 0f
    private var wave = 0f
    private var width = 0.8f
    private var bend = 0.3f
    private val quad = Path()

    override fun step(ears: Ears, dt: Float) {
        twist += dt * (0.5f + ears.level * 2.2f + ears.beat * 5f)
        wave += dt * (0.4f + ears.bass * 1.4f)
        width += (0.75f + ears.level * 0.45f - width) * min(1f, 4f * dt)
        bend += (0.25f + ears.bass * 0.8f - bend) * min(1f, 3f * dt)
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val segments = 130
        val step = size.width / segments
        val half = size.height * 0.2f * width
        val dark = lerp(Color(0xFF111113), play, 0.3f)
        fun edges(x: Float): Triple<Float, Float, Float> {
            val u = x / size.width
            val angle = u * 2.6f * PI.toFloat() + twist
            val centre = size.height / 2 +
                size.height * 0.2f * bend * sin(u * 5.6f + wave) +
                size.height * 0.06f * sin(u * 17f - wave * 1.3f)
            val c = cos(angle)
            return Triple(centre - half * c, centre + half * c, c)
        }
        var x = 0f
        var a = edges(0f)
        while (x < size.width) {
            val b = edges(x + step)
            val shade = abs(a.third)
            val colour = if (a.third > 0f) lerp(dark, play, shade) else lerp(Color(0xFF3A3A40), Color(0xFFD4D4D8), shade)
            quad.reset()
            quad.moveTo(x, a.first)
            quad.lineTo(x + step + 0.6f, b.first)
            quad.lineTo(x + step + 0.6f, b.second)
            quad.lineTo(x, a.second)
            quad.close()
            drawPath(quad, colour)
            a = b
            x += step
        }
    }
}

/** Mirror: a kaleidoscope whose pieces turn and grow with the music, reflected twelve ways. */
private class MirrorScene : Scene {
    private class Shard(val r0: Float, val r1: Float, val a0: Float, val a1: Float, val a2: Float, val colour: Int, val group: Int, val drift: Float)

    private val shards = Random(11).let { random ->
        List(10) { index ->
            val r0 = 0.06f + random.nextFloat() * 0.75f
            Shard(
                r0 = r0,
                r1 = min(1.05f, r0 + 0.15f + random.nextFloat() * 0.4f),
                a0 = random.nextFloat() * 0.5f,
                a1 = random.nextFloat() * 0.5f,
                a2 = random.nextFloat() * 0.5f,
                colour = index % 5,
                group = index % 5,
                drift = 0.3f + random.nextFloat() * 0.6f,
            )
        }
    }
    private var spin = 0f
    private var time = 0f
    private val shape = Path()
    private val circle = Path()

    override fun step(ears: Ears, dt: Float) {
        time += dt * (0.4f + ears.level)
        spin += dt * (4f + ears.level * 22f) + ears.beat * 0.6f
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val radius = min(size.width, size.height) / 2 * 0.96f
        val c = center
        val colours = listOf(play, Color.White, Color(0xFF3A3A40), lerp(play, Color.White, 0.45f), Color(0xFF1F1F23))
        circle.reset()
        circle.addOval(androidx.compose.ui.geometry.Rect(c, radius))
        clipPath(circle) {
            drawCircle(Color(0xFF151519), radius, c)
            for (turn in 0 until 6) {
                for (flip in listOf(1f, -1f)) {
                    withTransform({
                        rotate(turn * 60f + spin, c)
                        scale(1f, flip, c)
                    }) {
                        for ((index, shard) in shards.withIndex()) {
                            val grow = 0.65f + ears.range(shard.group * 5, shard.group * 5 + 4) * 0.7f
                            val sway = 0.12f * sin(time * shard.drift + index)
                            fun point(r: Float, a: Float) = Offset(
                                c.x + r * grow * radius * cos(a + sway),
                                c.y + r * grow * radius * sin(a + sway),
                            )
                            val p0 = point(shard.r0, shard.a0)
                            val p1 = point(shard.r1, shard.a1)
                            val p2 = point((shard.r0 + shard.r1) / 2, shard.a2)
                            shape.reset()
                            shape.moveTo(p0.x, p0.y)
                            shape.lineTo(p1.x, p1.y)
                            shape.lineTo(p2.x, p2.y)
                            shape.close()
                            drawPath(shape, colours[shard.colour], alpha = if (index % 3 == 2) 0.7f else 1f)
                        }
                    }
                }
            }
        }
        drawCircle(Color(0xFF3A3A40), radius, c, style = Stroke(2f * density))
    }
}

/** Flow: hundreds of short strokes like iron filings, combed into swirls the music pushes around. */
private class FlowScene : Scene {
    private var angles = FloatArray(0)
    private var columns = 0
    private var rows = 0
    private var time = 0f
    private val strength = FloatArray(3)
    private var length = 0.6f
    private var dt = 0f

    override fun step(ears: Ears, dt: Float) {
        this.dt = dt
        time += dt * (0.5f + ears.level * 0.8f)
        val groups = floatArrayOf(ears.range(0, 6), ears.range(7, 17), ears.range(18, 31))
        for (i in 0..2) {
            val target = 0.25f + groups[i] * 1.3f + ears.beat * 0.5f
            strength[i] += (target - strength[i]) * min(1f, 5f * dt)
        }
        length += (0.55f + ears.level * 0.6f - length) * min(1f, 6f * dt)
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val spacing = 13f * density
        val cols = (size.width / spacing).toInt()
        val rws = (size.height / spacing).toInt()
        if (cols != columns || rws != rows) {
            columns = cols
            rows = rws
            angles = FloatArray(cols * rws)
        }
        val left = (size.width - (cols - 1) * spacing) / 2
        val top = (size.height - (rws - 1) * spacing) / 2
        val cores = Array(3) { i ->
            Offset(
                size.width * (0.5f + 0.34f * sin(time * 0.13f * (i + 1) + i * 2.1f)),
                size.height * (0.5f + 0.34f * cos(time * 0.11f * (i + 2) + i * 1.3f)),
            )
        }
        val reach = 0.2f * size.width
        val turn = min(1f, 6f * dt)
        for (row in 0 until rws) {
            for (col in 0 until cols) {
                val px = left + col * spacing
                val py = top + row * spacing
                var vx = 0.3f
                var vy = 0f
                var near = 0f
                for (i in 0..2) {
                    val dx = px - cores[i].x
                    val dy = py - cores[i].y
                    val d2 = dx * dx + dy * dy + reach * reach * 0.05f
                    val pull = strength[i] * (if (i == 1) -1f else 1f) * reach * reach / d2
                    vx += -dy / reach * pull
                    vy += dx / reach * pull
                    near = max(near, exp(-d2 / (reach * reach * 0.35f)) * strength[i])
                }
                val cell = row * cols + col
                val want = atan2(vy, vx)
                var diff = want - angles[cell]
                while (diff > PI) diff -= (2 * PI).toFloat()
                while (diff < -PI) diff += (2 * PI).toFloat()
                angles[cell] += diff * turn
                val reachOfStroke = (4f + 7f * min(1f, hypot(vx, vy) * 0.5f)) * length * density
                val ux = cos(angles[cell]) * reachOfStroke
                val uy = sin(angles[cell]) * reachOfStroke
                val hot = near > 0.55f
                drawLine(
                    color = if (hot) play else Color.White.copy(alpha = (0.3f + 0.6f * near.coerceAtMost(1f))),
                    start = Offset(px - ux, py - uy),
                    end = Offset(px + ux, py + uy),
                    strokeWidth = (if (hot) 2.2f else 1.4f) * density,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** Smoke: soft smoke rising and curling, thicker and quicker when the music is louder. */
private class SmokeScene : Scene {
    private val capacity = 240
    private val x = FloatArray(capacity)
    private val y = FloatArray(capacity)
    private val age = FloatArray(capacity)
    private val life = FloatArray(capacity)
    private val size0 = FloatArray(capacity)
    private val seed = FloatArray(capacity)
    private val colour = IntArray(capacity)
    private val alive = BooleanArray(capacity)
    private val random = Random(5)
    private val sources = floatArrayOf(0.3f, 0.5f, 0.72f, 0.42f, 0.62f)
    private val owed = FloatArray(sources.size)
    private var rise = 0.2f

    override fun step(ears: Ears, dt: Float) {
        rise += (0.15f + ears.level * 0.5f - rise) * min(1f, 3f * dt)
        for (source in sources.indices) {
            owed[source] += dt * (2.5f + ears.level * 9f)
            val burst = ears.beat > 0.95f
            while (owed[source] >= 1f || burst && owed[source] >= 0f) {
                owed[source] -= 1f
                emit(source, big = burst)
                if (burst) break
            }
        }
        for (i in 0 until capacity) {
            if (!alive[i]) continue
            age[i] += dt
            if (age[i] >= life[i]) {
                alive[i] = false
                continue
            }
            y[i] -= rise * dt
            x[i] += sin(age[i] * 2.4f + seed[i]) * 0.06f * dt * (1f + age[i])
        }
    }

    private fun emit(source: Int, big: Boolean) {
        val slot = alive.indexOfFirst { !it }
        if (slot < 0) return
        alive[slot] = true
        x[slot] = sources[source] + (random.nextFloat() - 0.5f) * 0.03f
        y[slot] = 1.05f
        age[slot] = 0f
        life[slot] = 2.2f + random.nextFloat() * 1.4f
        size0[slot] = (if (big) 0.07f else 0.045f) * (0.8f + random.nextFloat() * 0.4f)
        seed[slot] = random.nextFloat() * 6f
        colour[slot] = source % 3
    }

    override fun DrawScope.draw(ears: Ears, play: Color) {
        val tints = listOf(play, Color.White, lerp(play, Color.White, 0.45f))
        val scale = min(size.width, size.height * 1.3f)
        for (i in 0 until capacity) {
            if (!alive[i]) continue
            val t = age[i] / life[i]
            val radius = size0[i] * scale * (1f + t * 2.2f)
            val centre = Offset(x[i] * size.width, y[i] * size.height)
            val fade = (if (t < 0.15f) t / 0.15f else 1f - (t - 0.15f) / 0.85f) * 0.42f
            val tint = tints[colour[i]]
            drawCircle(
                brush = Brush.radialGradient(listOf(tint.copy(alpha = fade), tint.copy(alpha = 0f)), centre, radius),
                radius = radius,
                center = centre,
            )
        }
    }
}
