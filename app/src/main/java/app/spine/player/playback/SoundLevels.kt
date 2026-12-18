package app.spine.player.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How loud each part of the sound is, for the visuals on Now playing.
 *
 * Measured by [SoundProcessor] on the audio it hands on, so no microphone permission is
 * needed and the effects the user turned on show up too.
 *
 * The processor works ahead of the speaker, by an amount that differs from phone to phone
 * and grows over Bluetooth. So nothing is guessed: each reading carries its place in the
 * song ([inputAtUs], told by the audio output as each block goes in), and the audio output
 * also reports the place being heard right now ([heardAt]), from the speaker's own clock.
 * A visual is handed the reading for the moment being heard.
 *
 * Nothing is measured while no visual is showing.
 */
object SoundLevels {
    /** Bands from the deepest bass to the top, spaced as the ear hears them. */
    const val BANDS = 32

    /** About three seconds of readings, more than any audio buffer holds. */
    private const val SLOTS = 280

    /** A frame on screen shows up a little after it is drawn; this much is looked ahead for it. */
    private const val SCREEN_AHEAD_US = 25_000L

    /** How many visuals are on screen; the processor measures only while one is. */
    @Volatile
    private var watchers = 0

    val wanted: Boolean get() = watchers > 0

    /**
     * Where in the song the block of sound now going into the processor starts, in the
     * audio output's own time; [UNKNOWN] when not told. Set on the playback thread.
     */
    @Volatile
    var inputAtUs: Long = UNKNOWN

    /** How fast the song plays, so the time between two reports can be filled in. */
    @Volatile
    var speed: Float = 1f

    const val UNKNOWN = Long.MIN_VALUE

    /**
     * Whether sound is coming out: told by the audio output on play and pause. Lets the
     * visuals keep moving, a little less exactly, if the place being heard goes unreported.
     */
    @Volatile
    var outputPlaying = false

    /** Whether the last [heard] found the exact moment (true) or fell back on a guess (false). */
    @Volatile
    var exact = true
        private set

    /** Without a report of what is heard, the readings are shown this long after they were made. */
    private const val GUESS_BEHIND_NANOS = 200_000_000L

    /** What [heard] counts: the kick drum, the snare, the hi-hats. */
    const val KICK = 0
    const val SNARE = 1
    const val HAT = 2
    const val HIT_KINDS = 3

    private val lock = Any()
    private val stamps = LongArray(SLOTS)
    private val readings = Array(SLOTS) { FloatArray(BANDS) }
    private val loudness = FloatArray(SLOTS)
    private val hits = Array(SLOTS) { IntArray(HIT_KINDS) }
    private val madeAt = LongArray(SLOTS)
    private var next = 0
    private var count = 0

    private var heardUs = UNKNOWN
    private var heardAtNanos = 0L

    fun watch() = synchronized(lock) { watchers++ }

    fun unwatch() = synchronized(lock) { watchers = max(0, watchers - 1) }

    /** The audio output's report of the place in the song being heard now. */
    fun heardAt(positionUs: Long) = synchronized(lock) {
        heardUs = positionUs
        heardAtNanos = System.nanoTime()
    }

    internal fun publish(bands: FloatArray, level: Float, counts: IntArray, atUs: Long) = synchronized(lock) {
        stamps[next] = atUs
        bands.copyInto(readings[next])
        loudness[next] = level
        counts.copyInto(hits[next])
        madeAt[next] = System.nanoTime()
        next = (next + 1) % SLOTS
        if (count < SLOTS) count++
    }

    /** Forgets what was measured: after a jump in the song, the old readings are of sound never heard. */
    internal fun clear() = synchronized(lock) { count = 0 }

    /**
     * Fills [into] with the bands being heard now, each 0 to 1, and returns the overall
     * loudness, 0 to 1. Paused, or with nothing playing, everything is 0. [counts] gets,
     * at [KICK], [SNARE] and [HAT], numbers that go up by one on every hit of each.
     */
    fun heard(into: FloatArray, counts: IntArray): Float = synchronized(lock) {
        val now = System.nanoTime()
        val index = exactly(now) ?: guessed(now) ?: return silence(into)
        readings[index].copyInto(into)
        for (kind in 0 until minOf(counts.size, HIT_KINDS)) counts[kind] = hits[index][kind]
        loudness[index]
    }

    /** The reading for the moment the output says is being heard, if it says. */
    private fun exactly(now: Long): Int? {
        // No report for a while: the output is paused, stopped, or not reporting.
        if (heardUs == UNKNOWN || now - heardAtNanos > 150_000_000L) return null
        val wantedUs = heardUs + ((now - heardAtNanos) / 1000L * speed).toLong() + SCREEN_AHEAD_US
        var index = -1
        for (back in 1..count) {
            val slot = (next - back + SLOTS) % SLOTS
            if (stamps[slot] <= wantedUs) {
                index = slot
                break
            }
        }
        if (index < 0 || wantedUs - stamps[index] > 100_000L) return null
        exact = true
        return index
    }

    /**
     * While sound is coming out but the exact moment cannot be found: the reading made a
     * little while ago, about as long as sound waits in the output before it is heard.
     */
    private fun guessed(now: Long): Int? {
        if (!outputPlaying || count == 0) return null
        val newest = (next - 1 + SLOTS) % SLOTS
        // Nothing measured lately: nothing is going through.
        if (now - madeAt[newest] > 400_000_000L) return null
        for (back in 1..count) {
            val slot = (next - back + SLOTS) % SLOTS
            if (now - madeAt[slot] >= GUESS_BEHIND_NANOS || back == count) {
                exact = false
                return slot
            }
        }
        return null
    }

    private fun silence(into: FloatArray): Float {
        into.fill(0f)
        return 0f
    }
}

/**
 * Reads the sound a block at a time and hands [SoundLevels] a reading every ~12 ms: the
 * level of each band, the overall loudness and a count of beats, each stamped with the
 * place in the song at the middle of what it measured. Runs on the audio thread.
 */
internal class LevelMeter {
    private val size = 2048
    private val hop = 512
    private val ring = FloatArray(size)
    private var at = 0
    private var have = 0
    private var sinceLast = 0
    private val real = FloatArray(size)
    private val imag = FloatArray(size)
    private val window = FloatArray(size) { 0.5f - 0.5f * cos(2.0 * PI * it / (size - 1)).toFloat() }
    private val bands = FloatArray(SoundLevels.BANDS)
    private val before = FloatArray(SoundLevels.BANDS)
    private var edges = IntArray(SoundLevels.BANDS + 1)
    private var rate = 0

    /**
     * The place in the song of the sound going through, counted sample by sample from a
     * place the audio output told: the first block after a jump goes straight through, so
     * its place is exact, and counting from there stays exact. (A later block may sit in
     * the processors before this one while the output is told about the next.)
     */
    private var clockUs = 0L
    private var clockFrames = 0L
    private var anchored = false

    // Hits: a sudden rise in a range of bands, well above how much it has lately been rising.
    // The kick drum is 40 to 200 Hz, the snare 200 Hz to 3.5 kHz, the hi-hats 5 to 16 kHz.
    private val onsets = arrayOf(Onsets(0..8, 0.12f, 0.2f), Onsets(9..23, 0.16f, 0.15f), Onsets(26..31, 0.12f, 0.09f))
    private val counts = IntArray(SoundLevels.HIT_KINDS)

    fun setRate(sampleRate: Int) {
        if (sampleRate == rate) return
        rate = sampleRate
        // From 40 Hz to 16 kHz, spaced evenly to the ear; each band at least one bin wide.
        val low = 40.0
        val high = minOf(16_000.0, sampleRate * 0.45)
        var last = 0
        edges = IntArray(SoundLevels.BANDS + 1) { band ->
            val hz = low * (high / low).pow(band.toDouble() / SoundLevels.BANDS)
            val bin = max((hz * size / sampleRate).toInt(), last + if (band == 0) 0 else 1)
            last = bin
            bin
        }
    }

    fun clear() {
        at = 0
        have = 0
        sinceLast = 0
        onsets.forEach { it.clear() }
        before.fill(0f)
        anchored = false
        SoundLevels.clear()
    }

    /** A block of sound is coming whose first sample is at [startUs] in the song, if known. */
    fun startBlock(startUs: Long) {
        if (startUs == SoundLevels.UNKNOWN || rate == 0) return
        val countedUs = clockUs + clockFrames * 1_000_000L / rate
        // Far from the count: the song jumped without a flush, so start counting again.
        if (!anchored || kotlin.math.abs(startUs - countedUs) > 300_000L) {
            clockUs = startUs
            clockFrames = 0
            anchored = true
        }
    }

    fun add(sample: Float) {
        ring[at] = sample
        at = (at + 1) % size
        if (have < size) have++
        clockFrames++
        sinceLast++
        if (have == size && sinceLast >= hop) {
            sinceLast = 0
            measure()
        }
    }

    private fun measure() {
        val start = at
        var power = 0f
        for (i in 0 until size) {
            val value = ring[(start + i) % size]
            power += value * value
            real[i] = value * window[i]
            imag[i] = 0f
        }
        fft(real, imag)
        // A full-scale tone comes out at size / 4 with this window: that is 0 dB.
        val full = size / 4f
        for (band in 0 until SoundLevels.BANDS) {
            var sum = 0f
            val from = edges[band]
            val to = max(edges[band + 1], from + 1)
            for (bin in from until to) sum += real[bin] * real[bin] + imag[bin] * imag[bin]
            bands[band] = toScale(sqrt(sum) / full)
        }
        val level = toScale(sqrt(power / size) * 1.41f)

        val readingUs = hop * 1_000_000L / rate
        val found = BooleanArray(onsets.size) { onsets[it].hit(bands, before, readingUs) }
        // Any sharp start touches every band a little. A kick rises mostly in the bass, a
        // snare mostly above it, so each is counted only where its own range rose most.
        val bassRise = onsets[SoundLevels.KICK].lastRisePerBand
        val midRise = onsets[SoundLevels.SNARE].lastRisePerBand
        if (found[SoundLevels.KICK] && bassRise > midRise) counts[SoundLevels.KICK]++
        if (found[SoundLevels.SNARE] && midRise >= bassRise) counts[SoundLevels.SNARE]++
        if (found[SoundLevels.HAT]) counts[SoundLevels.HAT]++
        bands.copyInto(before)

        // The window's middle is what this reading describes.
        val middleUs = clockUs + (clockFrames - size / 2) * 1_000_000L / rate
        SoundLevels.publish(bands, level, counts, middleUs)
    }

    /** Decibels from -60 to 0 as 0 to 1. */
    private fun toScale(amplitude: Float): Float {
        if (amplitude <= 1e-6f) return 0f
        return ((20f * log10(amplitude) + 60f) / 60f).coerceIn(0f, 1f)
    }

    /** An in-place radix-2 FFT. */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val stepRe = cos(angle).toFloat()
            val stepIm = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until length / 2) {
                    val a = i + k
                    val b = a + length / 2
                    val tRe = re[b] * wRe - im[b] * wIm
                    val tIm = re[b] * wIm + im[b] * wRe
                    re[b] = re[a] - tRe
                    im[b] = im[a] - tIm
                    re[a] += tRe
                    im[a] += tIm
                    val nextRe = wRe * stepRe - wIm * stepIm
                    wIm = wRe * stepIm + wIm * stepRe
                    wRe = nextRe
                }
                i += length
            }
            length = length shl 1
        }
    }
}

/**
 * Finds the hits of one instrument: a rise of its bands since the last reading that is
 * well above how much they have risen over the last second, and loud enough to matter
 * ([least], summed over the bands, scaled per band), no sooner than [gapSeconds] after the last.
 */
private class Onsets(private val bands: IntRange, least: Float, private val gapSeconds: Float) {
    private val least = least * (bands.last - bands.first + 1) / 9f
    private val rises = FloatArray(86)
    private var at = 0
    private var sinceUs = Long.MAX_VALUE / 2

    /** How much each of the bands rose at the last reading. */
    var lastRisePerBand = 0f
        private set

    fun clear() {
        rises.fill(0f)
        sinceUs = Long.MAX_VALUE / 2
    }

    fun hit(now: FloatArray, before: FloatArray, readingUs: Long): Boolean {
        var rise = 0f
        for (band in bands) rise += max(0f, now[band] - before[band])
        lastRisePerBand = rise / (bands.last - bands.first + 1)
        var mean = 0f
        for (value in rises) mean += value
        mean /= rises.size
        var spread = 0f
        for (value in rises) spread += (value - mean) * (value - mean)
        spread = sqrt(spread / rises.size)
        rises[at] = rise
        at = (at + 1) % rises.size
        sinceUs += readingUs
        if (rise > mean + 2.2f * spread && rise > least && sinceUs >= (gapSeconds * 1_000_000).toLong()) {
            sinceUs = 0
            return true
        }
        return false
    }
}
