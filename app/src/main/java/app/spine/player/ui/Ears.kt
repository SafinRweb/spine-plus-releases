package app.spine.player.ui

import android.util.Log
import app.spine.player.playback.SoundLevels
import kotlin.math.max
import kotlin.math.min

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

    /** Each band, 0 to 1, scaled like [level]: up at once, down gently. */
    val bands = FloatArray(SoundLevels.BANDS)

    private var wasExact: Boolean? = null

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
        for (band in bands.indices) {
            val want = ((raw[band] - (top - 0.5f)) / 0.5f).coerceIn(0f, 1f)
            bands[band] = if (want > bands[band]) want else bands[band] + (want - bands[band]) * min(1f, 6f * dt)
        }
        // For finding out on a phone whether the moment heard is being found exactly.
        if (loud > 0f && SoundLevels.exact != wasExact) {
            wasExact = SoundLevels.exact
            Log.i("SpineVisuals", if (SoundLevels.exact) "in time with the speaker" else "speaker not reporting; showing a close guess")
        }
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
