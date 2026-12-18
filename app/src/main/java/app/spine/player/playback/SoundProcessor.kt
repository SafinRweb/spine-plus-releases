package app.spine.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Everything the user has asked of the sound, in the form the processor needs. Made on the
 * main thread from [EqSettings] and [Effects] and handed over whole, so the audio thread
 * never sees half a change.
 */
class SoundShape(eq: EqSettings, effects: Effects) {
    /** Decibels per band of [EQ_BANDS_HZ], or null with the equalizer off. */
    val eqDb: FloatArray? = if (!eq.enabled) null else FloatArray(EQ_BANDS_HZ.size) { band ->
        eq.levelsMb.getOrElse(band) { 0 } / 100f + eq.tuning.db.getOrElse(band) { 0f }
    }.takeIf { levels -> levels.any { it != 0f } }
    val bassBoost = effects.bassBoost
    val wider = effects.wider
    val karaoke = effects.karaoke
    val nightMode = effects.nightMode
    val muffle = effects.muffle
    val orbitSeconds: Float? = if (effects.eightD) effects.orbit.secondsPerTurn else null
    val room: Room? = if (effects.reverb && effects.reverbAmount > 0f) effects.room else null
    val reverbAmount = effects.reverbAmount

    /** Nothing to do: the sound goes through untouched. */
    val neutral = eqDb == null && !bassBoost && !wider && !karaoke && !nightMode &&
        muffle == Muffle.None && orbitSeconds == null && room == null
}

/**
 * The app's own sound shaping, run on the player's audio before it reaches the speaker:
 * the ten-band equalizer with the headphone tuning under it, bass boost, wider stereo,
 * karaoke, the quick mixes' muffling, night mode, 8D and reverb, and a limiter last so
 * nothing the user turns up can crack. Doing it here rather than through the phone's
 * own effects means every phone sounds the same and has all of it.
 *
 * Works on 16-bit audio with one or two channels and always gives two, since 8D and
 * reverb need both ears. Anything else (surround, high-resolution float) goes through
 * untouched.
 */
class SoundProcessor : BaseAudioProcessor() {

    @Volatile
    var shape: SoundShape = SoundShape(EqSettings(), Effects())

    private var built: SoundShape? = null
    private var builtRate = 0
    private var channels = 2
    private var rate = 44_100

    // The stages, rebuilt when the shape or the sample rate changes.
    private var eq: Array<Biquad> = emptyArray()
    private var preGain = 1f
    private var muffles: Array<Biquad> = emptyArray()
    private var muffleGain = 1f
    private var karaokeLow = Biquad()
    private val compressor = Compressor()
    private val orbit = Orbit8D()
    private var reverb: Freeverb? = null
    private var limiterGain = 1f
    private var limiterRelease = 0f
    private val meter = LevelMeter()
    private var blockStartUs = SoundLevels.UNKNOWN

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        rate = inputAudioFormat.sampleRate
        meter.setRate(rate)
        return AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / (2 * channels)
        if (frames == 0) return
        val output = replaceOutputBuffer(frames * 4)
        blockStartUs = SoundLevels.inputAtUs
        val now = shape
        if (now !== built || rate != builtRate) build(now)

        if (now.neutral && limiterGain >= 1f) {
            // Untouched: copied as it is (a mono song is put in both ears).
            if (channels == 2) {
                output.put(inputBuffer)
            } else {
                repeat(frames) {
                    val sample = inputBuffer.getShort()
                    output.putShort(sample).putShort(sample)
                }
            }
            output.flip()
            measure(output)
            return
        }

        repeat(frames) {
            var left = inputBuffer.getShort() / 32768f
            var right = if (channels == 2) inputBuffer.getShort() / 32768f else left

            if (now.karaoke || now.wider) {
                val mid = (left + right) * 0.5f
                var side = (left - right) * 0.5f
                var keep = mid
                if (now.karaoke) {
                    // The voice sits in the middle: take the middle out, but keep its bass,
                    // or the kick drum and bass guitar would go with it.
                    keep = karaokeLow.left(mid)
                    side *= 1.3f
                }
                if (now.wider) side *= 1.6f
                left = keep + side
                right = keep - side
            }

            if (muffles.isNotEmpty()) {
                for (filter in muffles) {
                    left = filter.left(left)
                    right = filter.right(right)
                }
                if (now.muffle == Muffle.LoFi) {
                    // An old radio: nearly one channel, a little gritty.
                    val mid = (left + right) * 0.5f
                    left = tanh((mid + (left - mid) * 0.25f) * 1.6f) * 0.7f
                    right = tanh((mid + (right - mid) * 0.25f) * 1.6f) * 0.7f
                }
                left *= muffleGain
                right *= muffleGain
            }

            if (eq.isNotEmpty()) {
                left *= preGain
                right *= preGain
                for (filter in eq) {
                    left = filter.left(left)
                    right = filter.right(right)
                }
            }

            if (now.nightMode) {
                val gain = compressor.gain(max(abs(left), abs(right)))
                left *= gain
                right *= gain
            }

            if (now.orbitSeconds != null) {
                orbit.process((left + right) * 0.5f)
                left = orbit.outLeft
                right = orbit.outRight
            }

            reverb?.let { room ->
                room.process(left, right)
                val dry = 1f - now.reverbAmount * 0.45f
                val wet = now.reverbAmount * 2.2f
                left = left * dry + room.outLeft * wet
                right = right * dry + room.outRight * wet
            }

            // The limiter: turned down at once for a peak that would crack, back up slowly.
            val peak = max(abs(left), abs(right))
            if (peak * limiterGain > CEILING) limiterGain = CEILING / peak
            else limiterGain = min(1f, limiterGain + (1f - limiterGain) * limiterRelease + 1e-6f)
            left = (left * limiterGain).coerceIn(-1f, 1f)
            right = (right * limiterGain).coerceIn(-1f, 1f)

            output.putShort((left * 32767f).toInt().toShort())
            output.putShort((right * 32767f).toInt().toShort())
        }
        output.flip()
        measure(output)
    }

    /** Hands the sound as it leaves to the meter for the visuals, when one is showing. */
    private fun measure(output: ByteBuffer) {
        if (!SoundLevels.wanted) return
        meter.startBlock(blockStartUs)
        var at = output.position()
        val end = output.limit()
        while (at + 3 < end) {
            meter.add((output.getShort(at) + output.getShort(at + 2)) / 65536f)
            at += 4
        }
    }

    private fun build(now: SoundShape) {
        val before = built
        built = now
        val sampleRate = rate.toFloat()
        val newRate = rate != builtRate
        builtRate = rate

        val nyquistSafe = sampleRate * 0.45f
        val levels = now.eqDb
        val stages = ArrayList<Biquad>()
        if (levels != null) {
            EQ_BANDS_HZ.forEachIndexed { band, hz ->
                if (hz < nyquistSafe && levels[band] != 0f) stages += Biquad.peaking(sampleRate, hz.toFloat(), 1.41f, levels[band])
            }
        }
        if (now.bassBoost) stages += Biquad.lowShelf(sampleRate, 110f, 7f)
        // Room for the boost: half of the highest lift is taken off first, the limiter catches the rest.
        val lift = max((levels?.maxOrNull() ?: 0f), 0f) + if (now.bassBoost) 7f else 0f
        preGain = 10f.pow(-lift * 0.5f / 20f)
        eq = keepState(eq, stages.toTypedArray())

        muffles = when (now.muffle) {
            Muffle.None -> emptyArray()
            Muffle.NextRoom -> arrayOf(Biquad.lowPass(sampleRate, 420f, 0.7f), Biquad.lowPass(sampleRate, 420f, 0.7f))
            Muffle.LoFi -> arrayOf(Biquad.highPass(sampleRate, 320f, 0.7f), Biquad.lowPass(sampleRate, 3400f, 0.9f))
        }
        muffleGain = when (now.muffle) {
            Muffle.NextRoom -> 1.6f
            else -> 1f
        }
        if (newRate || before == null) karaokeLow = Biquad.lowPass(sampleRate, 170f, 0.7f)
        compressor.setUp(sampleRate)
        orbit.setUp(sampleRate, now.orbitSeconds ?: 9f)
        reverb = now.room?.let { room ->
            // A room switched on starts empty, so no old echo plays from it.
            val existing = reverb?.takeIf { !newRate && before?.room != null }
            (existing ?: Freeverb(sampleRate)).apply { setRoom(room) }
        }
        limiterRelease = 1f - exp(-1f / (0.12f * sampleRate))
    }

    /** New filters carry the old ones' memory, so dragging a band does not click. */
    private fun keepState(old: Array<Biquad>, new: Array<Biquad>): Array<Biquad> {
        if (old.size == new.size) new.forEachIndexed { index, filter -> filter.takeStateFrom(old[index]) }
        return new
    }

    override fun onFlush() {
        eq.forEach { it.clear() }
        muffles.forEach { it.clear() }
        karaokeLow.clear()
        compressor.clear()
        orbit.clear()
        reverb?.clear()
        limiterGain = 1f
        meter.clear()
    }

    override fun onReset() {
        built = null
        builtRate = 0
        reverb = null
        onFlush()
    }

    private companion object {
        const val CEILING = 0.97f
    }
}

/** A two-pole filter (the "cookbook" kind) with its memory for each ear. */
private class Biquad(
    private val b0: Float = 1f,
    private val b1: Float = 0f,
    private val b2: Float = 0f,
    private val a1: Float = 0f,
    private val a2: Float = 0f,
) {
    private var l1 = 0f
    private var l2 = 0f
    private var r1 = 0f
    private var r2 = 0f

    fun left(x: Float): Float {
        val y = b0 * x + l1
        l1 = b1 * x - a1 * y + l2
        l2 = b2 * x - a2 * y
        return y
    }

    fun right(x: Float): Float {
        val y = b0 * x + r1
        r1 = b1 * x - a1 * y + r2
        r2 = b2 * x - a2 * y
        return y
    }

    fun clear() {
        l1 = 0f; l2 = 0f; r1 = 0f; r2 = 0f
    }

    fun takeStateFrom(other: Biquad) {
        l1 = other.l1; l2 = other.l2; r1 = other.r1; r2 = other.r2
    }

    companion object {
        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Biquad((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (a1 / a0).toFloat(), (a2 / a0).toFloat())

        fun peaking(rate: Float, hz: Float, q: Float, db: Float): Biquad {
            val a = 10.0.pow(db / 40.0)
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * q)
            return make(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
        }

        fun lowShelf(rate: Float, hz: Float, db: Float): Biquad {
            val a = 10.0.pow(db / 40.0)
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / 2 * sqrt(2.0)
            val c = cos(w)
            val s = 2 * sqrt(a) * alpha
            return make(
                a * ((a + 1) - (a - 1) * c + s),
                2 * a * ((a - 1) - (a + 1) * c),
                a * ((a + 1) - (a - 1) * c - s),
                (a + 1) + (a - 1) * c + s,
                -2 * ((a - 1) + (a + 1) * c),
                (a + 1) + (a - 1) * c - s,
            )
        }

        fun lowPass(rate: Float, hz: Float, q: Float): Biquad {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            return make((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun highPass(rate: Float, hz: Float, q: Float): Biquad {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }
    }
}

/**
 * Night mode: quiet passages brought up and loud ones held down, so the volume can stay
 * where it is. A level follower (quick to rise, slow to fall) and a 3:1 slope above it.
 */
private class Compressor {
    private var level = 0f
    private var attack = 0f
    private var release = 0f

    fun setUp(rate: Float) {
        attack = 1f - exp(-1f / (0.005f * rate))
        release = 1f - exp(-1f / (0.2f * rate))
    }

    fun gain(peak: Float): Float {
        level += (peak - level) * if (peak > level) attack else release
        val db = 20f * ln(max(level, 1e-6f)) / LN10
        val over = db - THRESHOLD_DB
        val reduce = if (over > 0f) over * (1f - 1f / RATIO) else 0f
        return 10f.pow((MAKEUP_DB - reduce) / 20f)
    }

    fun clear() {
        level = 0f
    }

    private companion object {
        const val THRESHOLD_DB = -26f
        const val RATIO = 3f
        const val MAKEUP_DB = 8f
        val LN10 = ln(10f)
    }
}

/**
 * 8D: the song, made one voice, travels in a circle round the listener's head. Each ear's
 * share follows the angle; the ear further away hears it a fraction of a millisecond later
 * and a little duller, as a real head does, and behind the head it is duller still.
 */
private class Orbit8D {
    var outLeft = 0f
        private set
    var outRight = 0f
        private set

    private val history = FloatArray(128)
    private var at = 0
    private var phase = 0.0
    private var step = 0.0
    private var maxDelay = 0f
    private var dull = 0f
    private var lowLeft = 0f
    private var lowRight = 0f

    fun setUp(rate: Float, secondsPerTurn: Float) {
        step = 2 * PI / (secondsPerTurn * rate)
        maxDelay = 0.00066f * rate
        dull = exp(-2f * PI.toFloat() * 2_200f / rate)
    }

    fun process(voice: Float) {
        history[at] = voice
        val side = sin(phase).toFloat() // -1 left, +1 right
        val front = cos(phase).toFloat() // +1 in front, -1 behind
        phase += step
        if (phase > 2 * PI) phase -= 2 * PI

        val leftEar = delayed(max(side, 0f) * maxDelay)
        val rightEar = delayed(max(-side, 0f) * maxDelay)
        at = (at + 1) % history.size

        lowLeft = leftEar * (1f - dull) + lowLeft * dull
        lowRight = rightEar * (1f - dull) + lowRight * dull
        val behind = max(-front, 0f) * 0.4f
        val shadeLeft = (max(side, 0f) * 0.6f + behind).coerceAtMost(1f)
        val shadeRight = (max(-side, 0f) * 0.6f + behind).coerceAtMost(1f)

        // Equal power: as loud at the sides as in the middle.
        val pan = (side + 1f) * 0.25f * PI.toFloat()
        outLeft = cos(pan) * (leftEar * (1f - shadeLeft) + lowLeft * shadeLeft) * 1.25f
        outRight = sin(pan) * (rightEar * (1f - shadeRight) + lowRight * shadeRight) * 1.25f
    }

    private fun delayed(samples: Float): Float {
        val whole = samples.toInt()
        val part = samples - whole
        val size = history.size
        val a = history[(at - whole + size) % size]
        val b = history[(at - whole - 1 + size) % size]
        return a + (b - a) * part
    }

    fun clear() {
        history.fill(0f)
        lowLeft = 0f
        lowRight = 0f
    }
}

/**
 * Reverb in the well-known "Freeverb" design: eight echoing delay lines per ear that lose
 * a little treble each time round, then four that smear the echoes together.
 */
private class Freeverb(rate: Float) {
    var outLeft = 0f
        private set
    var outRight = 0f
        private set

    private val scale = rate / 44_100f
    private val combsLeft = COMBS.map { Comb((it * scale).toInt()) }
    private val combsRight = COMBS.map { Comb(((it + SPREAD) * scale).toInt()) }
    private val passesLeft = PASSES.map { AllPass((it * scale).toInt()) }
    private val passesRight = PASSES.map { AllPass(((it + SPREAD) * scale).toInt()) }

    fun setRoom(room: Room) {
        val feedback = 0.7f + room.size * 0.28f
        val damping = room.damping * 0.4f
        (combsLeft + combsRight).forEach {
            it.feedback = feedback
            it.damping = damping
        }
    }

    fun process(left: Float, right: Float) {
        val input = (left + right) * 0.015f + 1e-18f
        var l = 0f
        var r = 0f
        for (comb in combsLeft) l += comb.process(input)
        for (comb in combsRight) r += comb.process(input)
        for (pass in passesLeft) l = pass.process(l)
        for (pass in passesRight) r = pass.process(r)
        outLeft = l
        outRight = r
    }

    fun clear() {
        (combsLeft + combsRight).forEach { it.clear() }
        (passesLeft + passesRight).forEach { it.clear() }
    }

    private class Comb(size: Int) {
        private val buffer = FloatArray(size.coerceAtLeast(1))
        private var at = 0
        private var store = 0f
        var feedback = 0.84f
        var damping = 0.2f

        fun process(input: Float): Float {
            val output = buffer[at]
            store = output * (1f - damping) + store * damping
            buffer[at] = input + store * feedback
            at = (at + 1) % buffer.size
            return output
        }

        fun clear() {
            buffer.fill(0f)
            store = 0f
        }
    }

    private class AllPass(size: Int) {
        private val buffer = FloatArray(size.coerceAtLeast(1))
        private var at = 0

        fun process(input: Float): Float {
            val held = buffer[at]
            buffer[at] = input + held * 0.5f
            at = (at + 1) % buffer.size
            return held - input
        }

        fun clear() = buffer.fill(0f)
    }

    private companion object {
        val COMBS = listOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val PASSES = listOf(556, 441, 341, 225)
        const val SPREAD = 23
    }
}
