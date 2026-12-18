package app.spine.player.playback

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Applies the user's audio choices to the player: the equalizer and effects (shaped by
 * [processor]), the speed effect, the fade between songs, and evening out volume. Lives in
 * the playback service.
 *
 * The fade is a fade-out followed by a fade-in, not a true crossfade: the two songs do not
 * overlap, which would need a second player running alongside the first.
 */
class AudioShaper(
    private val player: Player,
    private val settings: AudioSettings,
    private val processor: SoundProcessor,
    scope: CoroutineScope,
) : Player.Listener {

    private val handler = Handler(Looper.getMainLooper())

    /** How much to turn the loaded song down, from its volume tag; 1 when it has none. */
    private var tagVolume = 1f

    /** True while the song that just started on its own is fading in. */
    private var fadingIn = false

    private val tick = object : Runnable {
        override fun run() {
            applyVolume()
            handler.postDelayed(this, TICK_MS)
        }
    }

    init {
        // Handed to the audio thread whole; it picks it up with the next piece of sound.
        scope.launch { combine(settings.eq, settings.effects, ::SoundShape).collect { processor.shape = it } }
        scope.launch {
            settings.effects.map { it.playbackSpeed }.distinctUntilChanged().collect { applySpeed() }
        }
        scope.launch { settings.fadeSeconds.collect { restartTick() } }
        scope.launch { settings.normalize.collect { applyVolume() } }
        player.addListener(this)
    }

    fun release() {
        handler.removeCallbacks(tick)
        player.removeListener(this)
    }

    /** The speed effect, with the pitch moving with it as on a record. */
    private fun applySpeed() {
        val speed = settings.effects.value.playbackSpeed
        SoundLevels.speed = speed
        if (player.playbackParameters.speed != speed || player.playbackParameters.pitch != speed) {
            player.playbackParameters = PlaybackParameters(speed, speed)
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) = restartTick()

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Only a song that follows on its own fades in; one the user picked starts at once.
        fadingIn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && settings.fadeSeconds.value > 0
        tagVolume = 1f
        applyVolume()
        // A speed chosen for one video does not carry over to the next song.
        applySpeed()
    }

    override fun onTracksChanged(tracks: Tracks) {
        tagVolume = replayGainDb(tracks)?.let { 10f.pow(it / 20f).coerceIn(0.1f, 1f) } ?: 1f
        applyVolume()
    }

    /** The fade only needs a clock while something is playing and a fade is switched on. */
    private fun restartTick() {
        handler.removeCallbacks(tick)
        if (player.isPlaying && settings.fadeSeconds.value > 0) handler.post(tick) else applyVolume()
    }

    private fun applyVolume() {
        var fade = 1f
        val fadeMs = settings.fadeSeconds.value * 1000L
        val duration = player.duration
        if (fadeMs > 0 && duration != C.TIME_UNSET && duration > fadeMs * 2) {
            val position = player.currentPosition
            val remaining = duration - position
            if (remaining < fadeMs) {
                fade = (remaining.toFloat() / fadeMs).coerceIn(0f, 1f)
            } else if (fadingIn) {
                val fadeInMs = fadeMs / 2
                if (position < fadeInMs) fade = (position.toFloat() / fadeInMs).coerceIn(0.05f, 1f) else fadingIn = false
            }
        }
        player.volume = fade * if (settings.normalize.value) tagVolume else 1f
    }

    /** Reads a ReplayGain track gain from the file's tags, in decibels, if it has one. */
    private fun replayGainDb(tracks: Tracks): Float? {
        for (group in tracks.groups) {
            for (index in 0 until group.length) {
                val metadata = group.getTrackFormat(index).metadata ?: continue
                for (entryIndex in 0 until metadata.length()) {
                    val text = when (val entry = metadata[entryIndex]) {
                        is VorbisComment -> entry.value.takeIf { entry.key.equals(REPLAYGAIN_TAG, ignoreCase = true) }
                        is TextInformationFrame ->
                            entry.values.firstOrNull().takeIf { entry.description.equals(REPLAYGAIN_TAG, ignoreCase = true) }
                        else -> null
                    }
                    // Written as "-6.54 dB".
                    text?.trim()?.substringBefore(' ')?.toFloatOrNull()?.let { return it }
                }
            }
        }
        return null
    }

    private companion object {
        const val TICK_MS = 100L
        const val REPLAYGAIN_TAG = "REPLAYGAIN_TRACK_GAIN"
    }
}
