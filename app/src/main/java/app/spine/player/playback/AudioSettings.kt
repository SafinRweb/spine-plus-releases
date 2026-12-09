package app.spine.player.playback

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The equalizer's ten bands, in hertz. The app shapes the sound itself (see [SoundProcessor]),
 * so every phone gets the same ten, whatever its own equalizer offers.
 */
val EQ_BANDS_HZ = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

/** How far a band can be pushed either way, in millibels (hundredths of a decibel). */
const val EQ_RANGE_MB = 1200

/** The equalizer shapes on offer. Custom is whatever the user has dragged the bands to. */
enum class EqPreset(val label: String, private val db: IntArray?) {
    Flat("Flat", intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
    Bass("Bass", intArrayOf(6, 6, 5, 3, 1, 0, 0, 0, 0, 0)),
    Vocal("Vocal", intArrayOf(-2, -2, -1, 1, 3, 4, 4, 3, 1, 0)),
    Rock("Rock", intArrayOf(5, 4, 3, 1, -1, -1, 1, 3, 4, 4)),
    Pop("Pop", intArrayOf(-1, 1, 3, 4, 3, 1, -1, -1, 0, 1)),
    Electronic("Electronic", intArrayOf(5, 4, 1, 0, -2, 1, 1, 2, 4, 5)),
    Classical("Classical", intArrayOf(4, 3, 2, 1, -1, -1, 0, 2, 3, 4)),
    LateNight("Late night", intArrayOf(-2, -1, 0, 1, 2, 2, 1, 0, -2, -3)),
    Custom("Custom", null);

    /** The preset's level for each of the ten bands, in millibels. */
    fun levels(): List<Int> = db?.map { it * 100 } ?: List(EQ_BANDS_HZ.size) { 0 }
}

/**
 * What the user listens on. Each kind colours sound its own way; the curve here is laid
 * under whatever preset is chosen, to even that out. Decibels at the ten bands.
 */
enum class Tuning(val label: String, val caption: String, val db: FloatArray) {
    None("Nothing", "No correction.", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    Earbuds(
        "Earbuds",
        "In the ear, wired or wireless. A little more bass, softer sharp highs.",
        floatArrayOf(3f, 3f, 2f, 0.5f, 0f, 0f, 0f, 1f, -2f, -2f),
    ),
    OverEar(
        "Over-ear headphones",
        "Closed cups. Clears the boom, brings back the top.",
        floatArrayOf(0f, -1f, -2f, -1f, 0f, 0f, 1f, 2f, 2f, 1f),
    ),
    OpenBack(
        "Open-back headphones",
        "Airy cups. Fills in the low end they leak.",
        floatArrayOf(4f, 3f, 2f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
    ),
    Speaker(
        "Phone speaker",
        "Louder voices, no bass it cannot play.",
        floatArrayOf(-8f, -6f, -3f, -1f, 1f, 2f, 3f, 2f, 1f, 0f),
    ),
    Car(
        "Car",
        "Cuts the cabin's boom, lifts voices over the road.",
        floatArrayOf(-1f, -3f, -3f, -1f, 0f, 1f, 2f, 2f, 1f, 0f),
    ),
}

data class EqSettings(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.Flat,
    /** One level per band of [EQ_BANDS_HZ], in millibels. */
    val levelsMb: List<Int> = EqPreset.Flat.levels(),
    val tuning: Tuning = Tuning.None,
)

/** How fast the song travels round the head in 8D. */
enum class Orbit(val label: String, val secondsPerTurn: Float) {
    Slow("Slow", 16f),
    Medium("Medium", 9f),
    Fast("Fast", 4.5f),
}

/** The rooms reverb can put the song in: how big, and how much the walls soak up the highs. */
enum class Room(val label: String, val size: Float, val damping: Float) {
    Room("Room", 0.62f, 0.55f),
    Studio("Studio", 0.74f, 0.45f),
    Hall("Hall", 0.86f, 0.3f),
    Church("Church", 0.94f, 0.2f),
}

/** A colour over the whole sound that only a quick mix sets. */
enum class Muffle { None, NextRoom, LoFi }

/** The record-like speeds on offer; the pitch moves with the speed. */
val SPEED_CHOICES = listOf(0.8f, 0.9f, 1.1f, 1.25f)

data class Effects(
    val eightD: Boolean = false,
    val orbit: Orbit = Orbit.Medium,
    val reverb: Boolean = false,
    val room: Room = Room.Hall,
    /** How much of the room is heard, 0 to 1. */
    val reverbAmount: Float = 0.4f,
    val bassBoost: Boolean = false,
    val wider: Boolean = false,
    val speedOn: Boolean = false,
    val speed: Float = 0.9f,
    val karaoke: Boolean = false,
    val nightMode: Boolean = false,
    val muffle: Muffle = Muffle.None,
    /** The quick mix these effects came from, until the user changes one of them. */
    val mix: QuickMix? = null,
) {
    /** How many effects are switched on, for the tab's "2 on". */
    val countOn: Int
        get() = listOf(eightD, reverb, bassBoost, wider, speedOn, karaoke, nightMode, muffle != Muffle.None).count { it }

    /** The speed the player should run at. */
    val playbackSpeed: Float get() = if (speedOn) speed else 1f
}

/** One tap for several effects at once. Tapping the chosen one again turns them all off. */
enum class QuickMix(val label: String, val caption: String, val effects: Effects) {
    Slowed(
        "Slowed + reverb",
        "Slower, in a hall",
        Effects(reverb = true, room = Room.Hall, reverbAmount = 0.45f, speedOn = true, speed = 0.85f),
    ),
    Nightcore("Nightcore", "Faster and higher", Effects(speedOn = true, speed = 1.2f, bassBoost = true)),
    Concert("Concert", "Big room, wide", Effects(reverb = true, room = Room.Church, reverbAmount = 0.35f, wider = true)),
    NextRoom("Next room", "Through the wall", Effects(muffle = Muffle.NextRoom, reverb = true, room = Room.Room, reverbAmount = 0.3f)),
    LoFi("Lo-fi", "Old radio", Effects(muffle = Muffle.LoFi, speedOn = true, speed = 0.9f)),
}

/**
 * The user's audio choices. One instance is shared by the screens, which change it, and
 * the playback service, which applies it, so a change is heard at once.
 */
class AudioSettings private constructor(context: Context) {

    private val prefs = context.getSharedPreferences("audio", Context.MODE_PRIVATE)

    private val _eq = MutableStateFlow(loadEq())
    val eq: StateFlow<EqSettings> = _eq.asStateFlow()

    private val _effects = MutableStateFlow(loadEffects())
    val effects: StateFlow<Effects> = _effects.asStateFlow()

    private val _fadeSeconds = MutableStateFlow(prefs.getInt(KEY_FADE, 0))

    /** How long each song fades out and the next fades in; 0 is off. */
    val fadeSeconds: StateFlow<Int> = _fadeSeconds.asStateFlow()

    private val _normalize = MutableStateFlow(prefs.getBoolean(KEY_NORMALIZE, false))

    /** Whether to turn loud songs down using the volume tags stored in their files. */
    val normalize: StateFlow<Boolean> = _normalize.asStateFlow()

    /** The Bluetooth headphones connected now, by the name they give; set by the playback service. */
    val headphones = MutableStateFlow<String?>(null)

    private val _remember = MutableStateFlow(prefs.getBoolean(KEY_REMEMBER, true))

    /** Whether the tuning chosen with headphones connected is picked again when they come back. */
    val rememberTuning: StateFlow<Boolean> = _remember.asStateFlow()

    fun setEq(settings: EqSettings) {
        val before = _eq.value
        _eq.value = settings
        prefs.edit {
            putBoolean(KEY_EQ_ON, settings.enabled)
            putString(KEY_EQ_PRESET, settings.preset.name)
            putString(KEY_EQ_LEVELS, settings.levelsMb.joinToString(","))
            putString(KEY_TUNING, settings.tuning.name)
        }
        // A tuning picked by hand with headphones connected is kept for them.
        val device = headphones.value
        if (settings.tuning != before.tuning && device != null && _remember.value) keepFor(device)
    }

    fun setEffects(effects: Effects) {
        _effects.value = effects
        prefs.edit {
            putString(
                KEY_EFFECTS,
                JSONObject()
                    .put("eightD", effects.eightD).put("orbit", effects.orbit.name)
                    .put("reverb", effects.reverb).put("room", effects.room.name)
                    .put("reverbAmount", effects.reverbAmount.toDouble())
                    .put("bassBoost", effects.bassBoost).put("wider", effects.wider)
                    .put("speedOn", effects.speedOn).put("speed", effects.speed.toDouble())
                    .put("karaoke", effects.karaoke).put("nightMode", effects.nightMode)
                    .put("muffle", effects.muffle.name).put("mix", effects.mix?.name ?: "")
                    .toString(),
            )
        }
    }

    fun setRememberTuning(on: Boolean) {
        _remember.value = on
        prefs.edit { putBoolean(KEY_REMEMBER, on) }
        // Switched on with headphones connected: what is chosen now is theirs.
        if (on) headphones.value?.let(::keepFor)
    }

    private fun keepFor(device: String) {
        val kept = JSONObject(prefs.getString(KEY_KEPT, null) ?: "{}").put(device, _eq.value.tuning.name)
        prefs.edit { putString(KEY_KEPT, kept.toString()) }
    }

    /** Called by the playback service as Bluetooth headphones come and go. */
    fun headphonesChanged(device: String?) {
        if (device == headphones.value) return
        headphones.value = device
        if (device == null || !_remember.value) return
        val name = JSONObject(prefs.getString(KEY_KEPT, null) ?: "{}").optString(device, "")
        val tuning = Tuning.entries.firstOrNull { it.name == name } ?: return
        if (tuning != _eq.value.tuning) setEq(_eq.value.copy(tuning = tuning))
    }

    fun setFadeSeconds(seconds: Int) {
        _fadeSeconds.value = seconds
        prefs.edit { putInt(KEY_FADE, seconds) }
    }

    fun setNormalize(on: Boolean) {
        _normalize.value = on
        prefs.edit { putBoolean(KEY_NORMALIZE, on) }
    }

    private fun loadEq(): EqSettings {
        val preset = EqPreset.entries.firstOrNull { it.name == prefs.getString(KEY_EQ_PRESET, null) } ?: EqPreset.Flat
        val saved = prefs.getString(KEY_EQ_LEVELS, "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        // Before 1.3 the bands were the phone's own, usually five: those levels do not fit ten.
        val levels = if (saved.size == EQ_BANDS_HZ.size) saved else preset.levels()
        return EqSettings(
            enabled = prefs.getBoolean(KEY_EQ_ON, false),
            preset = preset,
            levelsMb = levels.map { it.coerceIn(-EQ_RANGE_MB, EQ_RANGE_MB) },
            tuning = Tuning.entries.firstOrNull { it.name == prefs.getString(KEY_TUNING, null) } ?: Tuning.None,
        )
    }

    private fun loadEffects(): Effects {
        val json = prefs.getString(KEY_EFFECTS, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Effects()
        val none = Effects()
        return Effects(
            eightD = json.optBoolean("eightD"),
            orbit = Orbit.entries.firstOrNull { it.name == json.optString("orbit") } ?: none.orbit,
            reverb = json.optBoolean("reverb"),
            room = Room.entries.firstOrNull { it.name == json.optString("room") } ?: none.room,
            reverbAmount = json.optDouble("reverbAmount", none.reverbAmount.toDouble()).toFloat().coerceIn(0f, 1f),
            bassBoost = json.optBoolean("bassBoost"),
            wider = json.optBoolean("wider"),
            speedOn = json.optBoolean("speedOn"),
            speed = json.optDouble("speed", none.speed.toDouble()).toFloat().coerceIn(0.5f, 2f),
            karaoke = json.optBoolean("karaoke"),
            nightMode = json.optBoolean("nightMode"),
            muffle = Muffle.entries.firstOrNull { it.name == json.optString("muffle") } ?: Muffle.None,
            mix = QuickMix.entries.firstOrNull { it.name == json.optString("mix") },
        )
    }

    companion object {
        private const val KEY_EQ_ON = "eq_on"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_EQ_LEVELS = "eq_levels"
        private const val KEY_TUNING = "eq_tuning"
        private const val KEY_EFFECTS = "effects"
        private const val KEY_REMEMBER = "remember_tuning"
        private const val KEY_KEPT = "tuning_by_headphones"
        private const val KEY_FADE = "fade_seconds"
        private const val KEY_NORMALIZE = "normalize"

        /** The fade lengths offered, in seconds; 0 is off. */
        val FADE_CHOICES = listOf(0, 2, 4, 6, 8)

        @Volatile
        private var instance: AudioSettings? = null

        fun get(context: Context): AudioSettings =
            instance ?: synchronized(this) {
                instance ?: AudioSettings(context.applicationContext).also { instance = it }
            }
    }
}
