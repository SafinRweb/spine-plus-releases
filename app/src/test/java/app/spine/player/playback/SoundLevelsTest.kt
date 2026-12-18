package app.spine.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * The visuals must show each moment of the song when it is heard. Sound is fed through
 * the processor as the player would, each block told its place in the song, and the
 * readings are then asked for at places "being heard".
 */
class SoundLevelsTest {
    private val rate = 44_100

    /** What [SoundLevels] looks ahead for the screen; asked-for places are moved back by it. */
    private val screenAheadUs = 25_000L

    @Before
    fun setUp() {
        SoundLevels.speed = 1f
        SoundLevels.watch()
    }

    @After
    fun tearDown() = SoundLevels.unwatch()

    private fun play(seconds: Float, sample: (Int) -> Float) {
        val processor = SoundProcessor()
        processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val frames = (seconds * rate).toInt()
        val block = 1152
        var start = 0
        while (start < frames) {
            val count = minOf(block, frames - start)
            val input = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
            for (i in start until start + count) {
                val v = (sample(i) * 32767).toInt().toShort()
                input.putShort(v).putShort(v)
            }
            input.flip()
            SoundLevels.inputAtUs = start * 1_000_000L / rate
            processor.queueInput(input)
            processor.getOutput()
            start += count
        }
    }

    /** The bands heard when the speaker is at [atUs] in the song. */
    private fun heardAt(atUs: Long, beat: IntArray = IntArray(3)): Pair<FloatArray, Float> {
        SoundLevels.heardAt(atUs - screenAheadUs)
        val bands = FloatArray(SoundLevels.BANDS)
        val level = SoundLevels.heard(bands, beat)
        return bands to level
    }

    private fun loudestBand(bands: FloatArray) = bands.indices.maxBy { bands[it] }

    private fun tone(hz: Double, i: Int) = (0.5 * sin(2 * PI * hz * i / rate)).toFloat()

    @Test
    fun eachMomentShowsWhenItIsHeard() {
        // A low note for a second, then a high one.
        play(2f) { i -> if (i < rate) tone(300.0, i) else tone(3000.0, i) }
        // 300 Hz is band 10, 3 kHz band 23, of 32 from 40 Hz to 16 kHz.
        assertEquals(10f, loudestBand(heardAt(500_000).first).toFloat(), 1f)
        assertEquals(23f, loudestBand(heardAt(1_500_000).first).toFloat(), 1f)
        // Within 40 ms either side of the change, each side still shows its own note.
        assertEquals(10f, loudestBand(heardAt(960_000).first).toFloat(), 1f)
        assertEquals(23f, loudestBand(heardAt(1_040_000).first).toFloat(), 1f)
    }

    @Test
    fun aBeatLandsWhereItIsHeard() {
        // A thump every half second over a quiet hum.
        play(2f) { i ->
            val t = i.toFloat() / rate
            val sinceThump = t % 0.5f
            val thump = if (sinceThump < 0.08f) 0.8f * (1 - sinceThump / 0.08f) else 0f
            (thump * sin(2 * PI * 60 * t) + 0.02 * sin(2 * PI * 440 * t)).toFloat()
        }
        val before = IntArray(3)
        val after = IntArray(3)
        heardAt(960_000, before)
        heardAt(1_045_000, after)
        assertEquals("the thump at 1 s counts between 0.96 s and 1.045 s", before[0] + 1, after[0])
        val end = IntArray(3)
        heardAt(1_990_000, end)
        assertTrue("beats by 2 s: ${end[0]}", end[0] in 3..5)
    }

    @Test
    fun kickSnareAndHiHatAreToldApart() {
        // Two seconds of a drum pattern: kick on 0 and 1 s, snare on 0.5 and 1.5 s, hi-hat every quarter second.
        fun hit(t: Float, every: Float, offset: Float, length: Float, vararg hz: Double): Double {
            val since = ((t - offset) % every + every) % every
            if (since > length) return 0.0
            val fade = 1.0 - since / length
            return hz.sumOf { sin(2 * PI * it * t) } / hz.size * fade * fade
        }
        play(2f) { i ->
            val t = i.toFloat() / rate
            (0.7 * hit(t, 1f, 0f, 0.12f, 55.0, 70.0) +
                0.5 * hit(t, 1f, 0.5f, 0.1f, 320.0, 900.0, 1800.0, 2700.0) +
                0.25 * hit(t, 0.25f, 0.125f, 0.04f, 8000.0, 10_500.0, 12_500.0, 14_000.0) +
                0.01 * sin(2 * PI * 440 * t)).toFloat()
        }
        val counts = IntArray(3)
        heardAt(1_990_000, counts)
        assertTrue("kicks: ${counts[SoundLevels.KICK]}", counts[SoundLevels.KICK] in 2..3)
        assertTrue("snares: ${counts[SoundLevels.SNARE]}", counts[SoundLevels.SNARE] in 2..3)
        assertTrue("hi-hats: ${counts[SoundLevels.HAT]}", counts[SoundLevels.HAT] in 7..8)
        // The snare at 1.5 s lands where it is heard, and is not taken for a kick.
        val before = IntArray(3)
        val after = IntArray(3)
        heardAt(1_460_000, before)
        heardAt(1_545_000, after)
        assertEquals(before[SoundLevels.SNARE] + 1, after[SoundLevels.SNARE])
        assertEquals(before[SoundLevels.KICK], after[SoundLevels.KICK])
    }

    @Test
    fun pausedReadsAsNothing() {
        play(0.5f) { tone(300.0, it) }
        val (_, playing) = heardAt(300_000)
        assertTrue(playing > 0.5f)
        // No report from the speaker for a while: it is paused.
        Thread.sleep(200)
        val bands = FloatArray(SoundLevels.BANDS) { 1f }
        assertEquals(0f, SoundLevels.heard(bands, IntArray(1)), 0f)
        assertTrue(bands.all { it == 0f })
    }

    @Test
    fun playingWithoutReportsStillMoves() {
        SoundLevels.outputPlaying = true
        try {
            play(0.5f) { tone(300.0, it) }
            heardAt(300_000)
            // The output stops saying what is heard, but sound is still coming out.
            Thread.sleep(250)
            val bands = FloatArray(SoundLevels.BANDS)
            assertTrue(SoundLevels.heard(bands, IntArray(3)) > 0.5f)
            assertTrue(loudestBand(bands) in 10..11)
            assertFalse(SoundLevels.exact)
            // Nothing measured for a while: nothing is going through.
            Thread.sleep(300)
            assertEquals(0f, SoundLevels.heard(bands, IntArray(3)), 0f)
        } finally {
            SoundLevels.outputPlaying = false
        }
    }

    @Test
    fun soundNotYetMeasuredReadsAsNothing() {
        play(0.5f) { tone(300.0, it) }
        assertEquals(0f, heardAt(900_000).second, 0f)
    }
}
