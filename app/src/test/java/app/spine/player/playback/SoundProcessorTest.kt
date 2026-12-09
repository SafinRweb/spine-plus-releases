package app.spine.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundProcessorTest {

    private val rate = 44_100

    /** [seconds] of a song-like test sound: a low note and a high one, different in each ear. */
    private fun music(seconds: Float, channels: Int = 2, loud: Float = 0.9f): ShortArray {
        val frames = (seconds * rate).toInt()
        return ShortArray(frames * channels) { index ->
            val t = (index / channels).toDouble() / rate
            val ear = index % channels
            val value = loud * (0.6 * sin(2 * PI * 80 * t) + 0.4 * sin(2 * PI * (440 + ear * 220) * t))
            (value * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun run(processor: SoundProcessor, input: ShortArray, channels: Int = 2, chunkFrames: Int = 1024): ShortArray {
        processor.configure(AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        processor.flush()
        val out = ArrayList<Short>()
        var at = 0
        while (at < input.size) {
            val count = minOf(chunkFrames * channels, input.size - at)
            val buffer = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder())
            for (i in 0 until count) buffer.putShort(input[at + i])
            buffer.flip()
            processor.queueInput(buffer)
            val result = processor.output
            while (result.hasRemaining()) out += result.getShort()
            at += count
        }
        return out.toShortArray()
    }

    private fun everything() = SoundShape(
        EqSettings(enabled = true, preset = EqPreset.Custom, levelsMb = List(10) { 1200 }, tuning = Tuning.Earbuds),
        Effects(
            eightD = true, orbit = Orbit.Fast, reverb = true, room = Room.Church, reverbAmount = 1f,
            bassBoost = true, wider = true, karaoke = true, nightMode = true, muffle = Muffle.LoFi,
        ),
    )

    @Test
    fun withNothingOnTheSoundIsUntouched() {
        val input = music(1f)
        val output = run(SoundProcessor(), input)
        assertArrayEquals(input, output)
    }

    @Test
    fun aMonoSongComesOutInBothEars() {
        val input = music(0.5f, channels = 1)
        val output = run(SoundProcessor(), input, channels = 1)
        assertEquals(input.size * 2, output.size)
        for (frame in input.indices) {
            assertEquals(input[frame], output[frame * 2])
            assertEquals(input[frame], output[frame * 2 + 1])
        }
    }

    @Test
    fun everythingAtOnceStaysInsideTheLimitsAndIsNotSilent() {
        val processor = SoundProcessor().apply { shape = everything() }
        val output = run(processor, music(4f, loud = 1f))
        // The limiter's ceiling is 0.97 of full scale.
        assertTrue(output.all { abs(it.toInt()) <= 32_000 })
        val rms = sqrt(output.sumOf { it.toDouble() * it } / output.size) / 32768
        assertTrue("rms $rms", rms > 0.03 && rms < 0.97)
    }

    @Test
    fun eightDMovesTheSoundFromEarToEar() {
        val processor = SoundProcessor().apply { shape = SoundShape(EqSettings(), Effects(eightD = true, orbit = Orbit.Fast)) }
        val output = run(processor, music(4.5f))
        // Loudness of each ear over quarter-second slices.
        val slice = rate / 4
        val balance = (0 until output.size / 2 / slice).map { part ->
            var left = 0.0
            var right = 0.0
            for (frame in part * slice until (part + 1) * slice) {
                left += abs(output[frame * 2].toDouble())
                right += abs(output[frame * 2 + 1].toDouble())
            }
            (right - left) / (right + left)
        }
        assertTrue("goes right: $balance", balance.max() > 0.5)
        assertTrue("goes left: $balance", balance.min() < -0.5)
    }

    @Test
    fun reverbLeavesATailAfterTheSoundStops() {
        val processor = SoundProcessor().apply { shape = SoundShape(EqSettings(), Effects(reverb = true, room = Room.Hall, reverbAmount = 1f)) }
        val input = music(1f) + ShortArray(rate) // a second of sound, then a second of silence
        val output = run(processor, input)
        val tail = output.copyOfRange(output.size - rate * 2, output.size - rate * 3 / 2)
        assertTrue(tail.any { abs(it.toInt()) > 200 })
    }

    @Test
    fun karaokeTakesOutWhatIsInTheMiddle() {
        // The same high note in both ears, as a voice is mixed.
        val frames = rate
        val voice = ShortArray(frames * 2) { index ->
            (0.8 * sin(2 * PI * 1000 * (index / 2).toDouble() / rate) * 32767).toInt().toShort()
        }
        val processor = SoundProcessor().apply { shape = SoundShape(EqSettings(), Effects(karaoke = true)) }
        val output = run(processor, voice)
        val rms = sqrt(output.drop(rate / 2).sumOf { it.toDouble() * it } / (output.size - rate / 2)) / 32768
        assertTrue("rms $rms", rms < 0.05)
    }

    @Test
    fun changingEffectsWhilePlayingIsFine() {
        val processor = SoundProcessor()
        processor.configure(AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        val chunk = music(0.1f)
        repeat(60) { turn ->
            processor.shape = if (turn % 2 == 0) everything() else SoundShape(EqSettings(enabled = true, preset = EqPreset.Rock, levelsMb = EqPreset.Rock.levels()), Effects(reverb = turn % 3 == 0))
            val buffer = ByteBuffer.allocateDirect(chunk.size * 2).order(ByteOrder.nativeOrder())
            chunk.forEach { buffer.putShort(it) }
            buffer.flip()
            processor.queueInput(buffer)
            val out = processor.output
            assertEquals(chunk.size * 2, out.remaining())
        }
    }
}
