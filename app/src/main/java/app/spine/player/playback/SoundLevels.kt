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
 * needed and the effects the user turned on show up too. The processor works ahead of
 * the speaker by the length of the player's buffer, so each reading is kept with the
 * time it was taken and handed out [leadNanos] later, when that sound is being heard.
 *
 * Nothing is measured while no visual is showing.
 */
object SoundLevels {
    /** Bands from the deepest bass to the top, spaced as the ear hears them. */
    const val BANDS = 32

    private const val SLOTS = 160

    /** How many visuals are on screen; the processor measures only while one is. */
    @Volatile
    private var watchers = 0

    val wanted: Boolean get() = watchers > 0

    /** How far the processor works ahead of what is heard; longer over Bluetooth. */
    @Volatile
    var leadNanos: Long = 300_000_000L

    private val lock = Any()
    private val stamps = LongArray(SLOTS)
    private val readings = Array(SLOTS) { FloatArray(BANDS) }
    private val loudness = FloatArray(SLOTS)
    private val beats = IntArray(SLOTS)
    private var next = 0
    private var count = 0

    fun watch() = synchronized(lock) { watchers++ }

    fun unwatch() = synchronized(lock) { watchers = max(0, watchers - 1) }

    internal fun publish(bands: FloatArray, level: Float, beat: Int) = synchronized(lock) {
        stamps[next] = System.nanoTime()
        bands.copyInto(readings[next])
        loudness[next] = level
        beats[next] = beat
        next = (next + 1) % SLOTS
        if (count < SLOTS) count++
    }

    /** Forgets what was measured: after a jump in the song, the old readings are of sound never heard. */
    internal fun clear() = synchronized(lock) { count = 0 }

    /**
     * Fills [into] with the bands being heard now, each 0 to 1, and returns the overall
     * loudness, 0 to 1. With nothing playing everything is 0. [beat] gets a number that
     * goes up by one on every beat.
     */
    fun heard(into: FloatArray, beat: IntArray): Float = synchronized(lock) {
        val wantedAt = System.nanoTime() - leadNanos
        var index = -1
        for (back in 1..count) {
            val slot = (next - back + SLOTS) % SLOTS
            if (stamps[slot] <= wantedAt) {
                index = slot
                break
            }
        }
        // Paused, or nothing yet: the newest reading is long past.
        if (index < 0 || wantedAt - stamps[index] > 120_000_000L) {
            into.fill(0f)
            return 0f
        }
        readings[index].copyInto(into)
        beat[0] = beats[index]
        loudness[index]
    }
}

/**
 * Reads the sound a block at a time and hands [SoundLevels] a reading every ~20 ms: the
 * level of each band, the overall loudness and a count of beats. Runs on the audio thread.
 */
internal class LevelMeter {
    private val size = 2048
    private val hop = 1024
    private val ring = FloatArray(size)
    private var at = 0
    private var have = 0
    private var sinceLast = 0
    private val real = FloatArray(size)
    private val imag = FloatArray(size)
    private val window = FloatArray(size) { 0.5f - 0.5f * cos(2.0 * PI * it / (size - 1)).toFloat() }
    private val bands = FloatArray(SoundLevels.BANDS)
    private var edges = IntArray(SoundLevels.BANDS + 1)
    private var rate = 0

    // Beats: the bass jumping well above its recent average.
    private var bassAverage = 0f
    private var beats = 0
    private var sinceBeat = 0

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
        bassAverage = 0f
        SoundLevels.clear()
    }

    fun add(sample: Float) {
        ring[at] = sample
        at = (at + 1) % size
        if (have < size) have++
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

        val bass = (bands[0] + bands[1] + bands[2] + bands[3] + bands[4]) / 5f
        sinceBeat++
        // About 50 readings a second: a beat is no closer than a fifth of a second to the last.
        if (bass > bassAverage + 0.08f && bass > 0.35f && sinceBeat > 10) {
            beats++
            sinceBeat = 0
        }
        bassAverage += (bass - bassAverage) * 0.08f
        SoundLevels.publish(bands, level, beats)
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
