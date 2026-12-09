package app.spine.player.playback

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class SoundLevelsTest {
    private val rate = 44_100

    @Before
    fun setUp() {
        SoundLevels.leadNanos = 0
        SoundLevels.watch()
    }

    @After
    fun tearDown() = SoundLevels.unwatch()

    private fun play(seconds: Float, sample: (Int) -> Float) {
        val processor = SoundProcessor()
        processor.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(rate, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        processor.flush()
        val frames = (seconds * rate).toInt()
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (sample(i) * 32767).toInt().toShort()
            input.putShort(v).putShort(v)
        }
        input.flip()
        while (input.hasRemaining()) {
            val chunk = input.duplicate().order(ByteOrder.nativeOrder())
            val take = minOf(input.remaining(), 4096)
            chunk.limit(chunk.position() + take)
            processor.queueInput(chunk)
            input.position(input.position() + take)
            processor.getOutput()
        }
    }

    @Test
    fun aToneLightsItsOwnBand() {
        play(0.5f) { 0.5f * sin(2 * PI * 1000 * it / rate).toFloat() }
        val bands = FloatArray(SoundLevels.BANDS)
        val level = SoundLevels.heard(bands, IntArray(1))
        val loudest = bands.indices.maxBy { bands[it] }
        // 40 Hz to 16 kHz in 32 steps: 1 kHz sits in band 17.
        assertEquals(17f, loudest.toFloat(), 1f)
        assertTrue("the tone is loud: $level", level > 0.8f)
        assertTrue("the bass is quiet: ${bands[2]}", bands[2] < bands[loudest] - 0.3f)
    }

    @Test
    fun bassThumpsCountAsBeats() {
        val beat = IntArray(1)
        // Two seconds of a thump every half second, over a quiet hum.
        play(2f) { i ->
            val t = i.toFloat() / rate
            val sinceThump = t % 0.5f
            val thump = if (sinceThump < 0.08f) 0.8f * (1 - sinceThump / 0.08f) else 0f
            (thump * sin(2 * PI * 60 * t) + 0.02 * sin(2 * PI * 440 * t)).toFloat()
        }
        SoundLevels.heard(FloatArray(SoundLevels.BANDS), beat)
        assertTrue("beats heard: ${beat[0]}", beat[0] in 3..5)
    }

    @Test
    fun silenceAfterPauseReadsAsNothing() {
        play(0.3f) { 0.5f * sin(2 * PI * 300 * it / rate).toFloat() }
        SoundLevels.leadNanos = 500_000_000L
        val bands = FloatArray(SoundLevels.BANDS) { 1f }
        assertEquals(0f, SoundLevels.heard(bands, IntArray(1)), 0f)
        assertTrue(bands.all { it == 0f })
    }
}
