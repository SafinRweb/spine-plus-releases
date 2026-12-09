package app.spine.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spine.player.playback.EQ_BANDS_HZ
import app.spine.player.playback.EQ_RANGE_MB
import app.spine.player.playback.Effects
import app.spine.player.playback.EqPreset
import app.spine.player.playback.EqSettings
import app.spine.player.playback.Muffle
import app.spine.player.playback.Orbit
import app.spine.player.playback.QuickMix
import app.spine.player.playback.Room
import app.spine.player.playback.SPEED_CHOICES
import app.spine.player.playback.Tuning
import app.spine.player.ui.components.BackLink
import app.spine.player.ui.components.SpineIcons
import app.spine.player.ui.components.SpineSwitch
import app.spine.player.ui.components.rememberFeel
import app.spine.player.ui.components.rotateVertically
import app.spine.player.ui.theme.BarlowCondensed
import app.spine.player.ui.theme.Ink
import app.spine.player.ui.theme.InkLine
import app.spine.player.ui.theme.InkMuted
import app.spine.player.ui.theme.InkRaised
import app.spine.player.ui.theme.OnPlayMuted
import app.spine.player.ui.theme.Play
import kotlin.math.roundToInt

private enum class SoundTab(val label: String) { Equalizer("Equalizer"), Effects("Effects") }

/**
 * Sound: the equalizer on one tab, the effects on the other. The equalizer is ten bands,
 * each a spine filled up to its level, over a curve for the headphones in use ("Tuned
 * for"). The effects are 8D, reverb and the rest, with quick mixes that set several at
 * once. Every change is heard at once.
 */
@Composable
fun SoundScreen(
    eq: EqSettings,
    effects: Effects,
    /** The Bluetooth headphones connected now, if any. */
    headphones: String?,
    rememberTuning: Boolean,
    backLabel: String,
    onBack: () -> Unit,
    onEq: (EqSettings) -> Unit,
    onEffects: (Effects) -> Unit,
    onRememberTuning: (Boolean) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(SoundTab.Equalizer) }
    var tuningOpen by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Ink)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(start = 20.dp, top = 28.dp, end = 20.dp),
        ) {
            BackLink(text = backLabel, onClick = onBack, color = Color.White)
            Text(
                text = "SOUND",
                modifier = Modifier.padding(top = 4.dp),
                color = Color.White,
                fontFamily = BarlowCondensed,
                fontSize = 40.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).selectableGroup().offset(x = (-6).dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SoundTab.entries.forEach { each ->
                        Underlined(
                            text = each.label,
                            detail = if (each == SoundTab.Effects && effects.countOn > 0) "${effects.countOn} on" else null,
                            selected = each == tab,
                            onClick = { tab = each },
                            role = Role.Tab,
                            fontSize = 16,
                        )
                    }
                }
                if (tab == SoundTab.Equalizer) {
                    SpineSwitch(
                        checked = eq.enabled,
                        onCheckedChange = { onEq(eq.copy(enabled = it)) },
                        label = "Equalizer",
                        onInk = true,
                    )
                }
            }
            when (tab) {
                SoundTab.Equalizer -> EqualizerTab(eq = eq, onEq = onEq, onOpenTuning = { tuningOpen = true })
                SoundTab.Effects -> EffectsTab(effects = effects, onEffects = onEffects)
            }
        }

        TunedForSheet(
            open = tuningOpen,
            tuning = eq.tuning,
            headphones = headphones,
            remember = rememberTuning,
            // Picking a tuning means wanting it heard, so it turns the equalizer on.
            onPick = { onEq(eq.copy(tuning = it, enabled = true)) },
            onRemember = onRememberTuning,
            onDismiss = { tuningOpen = false },
        )
    }
}

/** A word that is underlined when chosen: the tabs, and the equalizer's presets. */
@Composable
private fun Underlined(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    role: Role,
    fontSize: Int = 15,
    detail: String? = null,
) {
    val feel = rememberFeel()
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .selectable(selected = selected, role = role) {
                feel.tap()
                onClick()
            }
            .drawBehind {
                if (selected) {
                    val thickness = 2.dp.toPx()
                    drawRect(Color.White, Offset(0f, size.height - thickness), Size(size.width, thickness))
                }
            }
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else InkMuted,
            fontSize = fontSize.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        if (detail != null) Text(text = detail, color = InkMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EqualizerTab(eq: EqSettings, onEq: (EqSettings) -> Unit, onOpenTuning: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        // What the user listens on, and the way to change it.
        Row(
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .background(InkRaised)
                .clickable(role = Role.Button, onClick = onOpenTuning)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeadphonesIcon()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(text = "TUNED FOR", color = InkMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
                Text(text = eq.tuning.label, color = Color.White, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            }
            Text(text = "Change", color = InkMuted, fontSize = 15.sp)
            Icon(SpineIcons.ChevronRight, contentDescription = null, tint = InkMuted, modifier = Modifier.size(18.dp))
        }

        Row(
            modifier = Modifier
                .padding(top = 6.dp)
                .offset(x = (-7).dp)
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            EqPreset.entries.forEach { preset ->
                Underlined(
                    text = preset.label,
                    selected = preset == eq.preset,
                    role = Role.Tab,
                    onClick = {
                        // Custom keeps the levels as they are; the others load their shape.
                        val levels = if (preset == EqPreset.Custom) eq.levelsMb else preset.levels()
                        onEq(eq.copy(enabled = true, preset = preset, levelsMb = levels))
                    },
                )
            }
            Spacer(Modifier.width(20.dp))
        }
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // The scale down the left edge.
            Column(
                modifier = Modifier.fillMaxHeight().width(32.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                val top = EQ_RANGE_MB / 100
                Text(text = "+$top", color = InkMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(text = "0 dB", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(text = "−$top", color = InkMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            EQ_BANDS_HZ.forEachIndexed { index, hz ->
                BandSpine(
                    hz = hz,
                    levelMb = eq.levelsMb.getOrElse(index) { 0 },
                    enabled = eq.enabled,
                    onLevel = { levelMb ->
                        val levels = List(EQ_BANDS_HZ.size) { band ->
                            if (band == index) levelMb else eq.levelsMb.getOrElse(band) { 0 }
                        }
                        onEq(eq.copy(enabled = true, preset = EqPreset.Custom, levelsMb = levels))
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

/** One band as a spine: filled from the bottom up to its level, with a line at 0 dB. */
@Composable
private fun BandSpine(
    hz: Int,
    levelMb: Int,
    enabled: Boolean,
    onLevel: (levelMb: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val span = 2 * EQ_RANGE_MB
    // Quicker than the playback fill: this follows a finger.
    val fraction by animateFloatAsState(
        targetValue = (levelMb + EQ_RANGE_MB).toFloat() / span,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "band level",
    )
    val current by rememberUpdatedState(levelMb)
    val feel = rememberFeel()
    // Each decibel the level lands on is felt as a step, like a notched dial.
    val report by rememberUpdatedState(onLevel)
    val setLevel: (Int) -> Unit = { level ->
        if (level != current) {
            feel.step()
            report(level)
        }
    }
    val labelSize = with(LocalDensity.current) { 17.dp.toSp() }
    val name = if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
    val db = (levelMb / 100f).roundToInt()

    // Where a touch is, from the bottom of the spine to the top, becomes the level.
    fun levelAt(y: Float, height: Int): Int {
        val touched = (1f - y / height).coerceIn(0f, 1f)
        // Snap to whole decibels so the number above does not jitter.
        return ((-EQ_RANGE_MB + touched * span) / 100f).roundToInt() * 100
    }

    BoxWithConstraints(
        modifier = modifier
            .background(InkRaised)
            .drawBehind {
                val filled = size.height * fraction
                drawRect(
                    color = if (enabled) Play else InkLine,
                    topLeft = Offset(0f, size.height - filled),
                    size = Size(size.width, filled),
                )
                drawRect(Color.White, Offset(0f, size.height * 0.5f), Size(size.width, 1.dp.toPx()))
            }
            .pointerInput(Unit) {
                detectTapGestures { offset -> setLevel(levelAt(offset.y, size.height)) }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    setLevel(levelAt(change.position.y, size.height))
                }
            }
            .semantics { contentDescription = "$name, ${if (db > 0) "plus " else ""}$db decibels" }
            .padding(vertical = 10.dp),
    ) {
        // The number rides just above the level, so it moves with the finger. Near the
        // bottom it stops short of the band's name.
        val inner = constraints.maxHeight
        Text(
            text = if (db > 0) "+$db" else if (db < 0) "−${-db}" else "0",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .offset {
                    val edge = 10.dp.roundToPx()
                    val levelTop = ((inner + 2 * edge) * (1f - fraction)).roundToInt() - edge
                    val lowest = (inner - 110.dp.roundToPx()).coerceAtLeast(0)
                    IntOffset(0, (levelTop - 26.dp.roundToPx()).coerceIn(0, lowest))
                },
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = name.uppercase(),
            modifier = Modifier.align(Alignment.BottomCenter).rotateVertically(),
            color = Color.White,
            fontFamily = BarlowCondensed,
            fontSize = labelSize,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun EffectsTab(effects: Effects, onEffects: (Effects) -> Unit) {
    // A change made by hand means the effects no longer are a quick mix, and the mixes' own
    // colouring (which has no switch of its own) goes with it.
    val change: (Effects) -> Unit = { onEffects(it.copy(mix = null, muffle = Muffle.None)) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 24.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = "QUICK MIXES", color = InkMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
        val feel = rememberFeel()
        Row(
            modifier = Modifier
                .padding(bottom = 6.dp)
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QuickMix.entries.forEach { mix ->
                val chosen = effects.mix == mix
                Column(
                    modifier = Modifier
                        .width(136.dp)
                        .defaultMinSize(minHeight = 64.dp)
                        .background(if (chosen) Play else InkRaised)
                        .selectable(selected = chosen, role = Role.RadioButton) {
                            feel.tap()
                            // The chosen one again turns its effects off.
                            onEffects(if (chosen) Effects(orbit = effects.orbit, room = effects.room) else mix.effects.copy(mix = mix))
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(text = mix.label, color = Color.White, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(text = mix.caption, color = if (chosen) OnPlayMuted else InkMuted, fontSize = 13.sp, lineHeight = 17.sp)
                }
            }
        }

        EffectBlock(
            name = "8D audio",
            caption = "The song circles around your head. Best with headphones.",
            on = effects.eightD,
            onChange = { change(effects.copy(eightD = it)) },
            icon = { OrbitIcon() },
        ) {
            LabelledChips(
                label = "Speed",
                choices = Orbit.entries,
                chosen = effects.orbit,
                name = { it.label },
                onPick = { change(effects.copy(orbit = it)) },
            )
        }

        EffectBlock(
            name = "Reverb",
            caption = "Plays it in a bigger room.",
            on = effects.reverb,
            onChange = { change(effects.copy(reverb = it)) },
            icon = { RoomIcon() },
        ) {
            Chips(choices = Room.entries, chosen = effects.room, name = { it.label }, onPick = { change(effects.copy(room = it)) })
            AmountBar(
                label = "Amount",
                value = effects.reverbAmount,
                onValue = { change(effects.copy(reverbAmount = it)) },
            )
        }

        EffectBlock(
            name = "Bass boost",
            caption = "More low end, on top of the equalizer.",
            on = effects.bassBoost,
            onChange = { change(effects.copy(bassBoost = it)) },
        )
        EffectBlock(
            name = "Wider stereo",
            caption = "Pushes left and right further apart.",
            on = effects.wider,
            onChange = { change(effects.copy(wider = it)) },
        )
        EffectBlock(
            name = "Speed",
            caption = "Slowed or sped up, the pitch moving with it like a record.",
            on = effects.speedOn,
            onChange = { change(effects.copy(speedOn = it)) },
        ) {
            // A quick mix's own speed (0.85, 1.2) is shown as chosen when it matches none.
            Chips(
                choices = SPEED_CHOICES,
                chosen = SPEED_CHOICES.firstOrNull { kotlin.math.abs(it - effects.speed) < 0.01f },
                name = { speed -> "${speed}×".replace(".0×", "×") },
                onPick = { change(effects.copy(speed = it)) },
            )
        }
        EffectBlock(
            name = "Karaoke",
            caption = "Takes the singer's voice out of most songs, so you can sing.",
            on = effects.karaoke,
            onChange = { change(effects.copy(karaoke = it)) },
        )
        EffectBlock(
            name = "Night mode",
            caption = "Quiet parts louder, loud parts softer. For late nights and the car.",
            on = effects.nightMode,
            onChange = { change(effects.copy(nightMode = it)) },
        )
    }
}

/** One effect: its name, what it does and its switch; its own controls show while it is on. */
@Composable
private fun EffectBlock(
    name: String,
    caption: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    icon: (@Composable () -> Unit)? = null,
    controls: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(InkRaised)
            .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = if (on && controls != null) 14.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            icon?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = name.uppercase(),
                    color = Color.White,
                    fontFamily = BarlowCondensed,
                    fontSize = 26.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(text = caption, color = InkMuted, fontSize = 14.sp, lineHeight = 18.sp)
            }
            SpineSwitch(checked = on, onCheckedChange = onChange, label = name, onInk = true)
        }
        if (on && controls != null) controls()
    }
}

@Composable
internal fun <T> LabelledChips(label: String, choices: List<T>, chosen: T?, name: (T) -> String, onPick: (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = label, color = InkMuted, fontSize = 14.sp, modifier = Modifier.width(52.dp))
        Box(Modifier.weight(1f)) { Chips(choices, chosen, name, onPick) }
    }
}

/** A row of equal blocks to choose one from; the chosen one is white. */
@Composable
internal fun <T> Chips(choices: List<T>, chosen: T?, name: (T) -> String, onPick: (T) -> Unit) {
    val feel = rememberFeel()
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { choice ->
            val selected = choice == chosen
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 44.dp)
                    .background(if (selected) Color.White else Color.White.copy(alpha = 0.07f))
                    .selectable(selected = selected, role = Role.RadioButton) {
                        feel.tap()
                        onPick(choice)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = name(choice),
                    color = if (selected) Color(0xFF111113) else Color.White,
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** A bar to drag or tap for an amount from 0 to 1, with the percentage beside it. */
@Composable
internal fun AmountBar(label: String, value: Float, onValue: (Float) -> Unit) {
    val report by rememberUpdatedState(onValue)
    val feel = rememberFeel()
    val last = remember { intArrayOf((value * 20).roundToInt()) }
    // Steps of 5%, each felt as it is passed.
    val set: (Float) -> Unit = { raw ->
        val step = (raw.coerceIn(0f, 1f) * 20).roundToInt()
        if (step != last[0]) {
            last[0] = step
            feel.step()
            report(step / 20f)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = label, color = InkMuted, fontSize = 14.sp, modifier = Modifier.width(52.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .pointerInput(Unit) { detectTapGestures { set(it.x / size.width) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        set(change.position.x / size.width)
                    }
                }
                .semantics { contentDescription = "$label, ${(value * 100).roundToInt()} percent" }
                .drawBehind {
                    val y = size.height / 2
                    val line = 4.dp.toPx()
                    drawRect(InkLine, Offset(0f, y - line / 2), Size(size.width, line))
                    drawRect(Play, Offset(0f, y - line / 2), Size(size.width * value, line))
                    val knob = 6.dp.toPx()
                    val tall = 22.dp.toPx()
                    val x = (size.width * value - knob / 2).coerceIn(0f, size.width - knob)
                    drawRect(Color.White, Offset(x, y - tall / 2), Size(knob, tall))
                },
        )
        Text(
            text = "${(value * 100).roundToInt()}%",
            color = Color.White,
            fontSize = 14.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(40.dp),
        )
    }
}

/**
 * "Tuned for": what the user listens on. A tap changes it at once and the sheet stays open,
 * so the kinds can be compared by ear.
 */
@Composable
private fun TunedForSheet(
    open: Boolean,
    tuning: Tuning,
    headphones: String?,
    remember: Boolean,
    onPick: (Tuning) -> Unit,
    onRemember: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    BackHandler(enabled = open, onBack = onDismiss)
    val feel = rememberFeel()

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = open, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pointerInput(Unit) { detectTapGestures { dismiss() } },
            )
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it },
            exit = slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(InkRaised)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(text = "EQUALIZER", color = InkMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
                    Text(
                        text = "TUNED FOR",
                        color = Color.White,
                        fontFamily = BarlowCondensed,
                        fontSize = 36.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Each kind of headphone colours sound its own way. Pick yours and the equalizer evens it out, under any preset you choose.",
                        modifier = Modifier.padding(top = 4.dp),
                        color = InkMuted,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                    )
                }
                Column(Modifier.selectableGroup()) {
                    Tuning.entries.forEach { each ->
                        val chosen = each == tuning
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .background(if (chosen) Play else Color.Transparent)
                                .selectable(selected = chosen, role = Role.RadioButton) {
                                    feel.tap()
                                    onPick(each)
                                }
                                .drawBehind {
                                    if (!chosen) drawRect(InkLine, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
                                }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CurveIcon(each.db, if (each == Tuning.None) InkMuted else Color.White)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(text = each.label, color = Color.White, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                                Text(text = each.caption, color = if (chosen) OnPlayMuted else InkMuted, fontSize = 13.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(text = "Remember for these headphones", color = Color.White, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (headphones != null) {
                                "When $headphones connect again, this is picked by itself."
                            } else {
                                "When the same Bluetooth headphones connect again, this is picked by itself."
                            },
                            color = InkMuted,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    SpineSwitch(checked = remember, onCheckedChange = onRemember, label = "Remember for these headphones", onInk = true)
                }
            }
        }
    }
}

/** A small line showing a tuning's curve across the bands, lows on the left. */
@Composable
private fun CurveIcon(db: FloatArray, colour: Color) {
    Canvas(Modifier.size(width = 56.dp, height = 28.dp)) {
        val path = Path()
        val step = size.width / (db.size - 1)
        db.forEachIndexed { index, level ->
            val x = index * step
            val y = size.height / 2 - level / 8f * (size.height / 2)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, colour, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun HeadphonesIcon() {
    Canvas(Modifier.size(26.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        val unit = size.width / 24f
        val band = Path().apply {
            moveTo(4 * unit, 15 * unit)
            lineTo(4 * unit, 12 * unit)
            cubicTo(4 * unit, 1.5f * unit, 20 * unit, 1.5f * unit, 20 * unit, 12 * unit)
            lineTo(20 * unit, 15 * unit)
        }
        drawPath(band, Color.White, style = stroke)
        drawRect(Color.White, Offset(4 * unit, 14 * unit), Size(3.5f * unit, 6.5f * unit))
        drawRect(Color.White, Offset(16.5f * unit, 14 * unit), Size(3.5f * unit, 6.5f * unit))
    }
}

/** 8D's mark: a dot going round a head. */
@Composable
private fun OrbitIcon() {
    Canvas(Modifier.size(44.dp)) {
        val centre = Offset(size.width / 2, size.height / 2)
        drawCircle(
            Color(0xFF5C5C64),
            radius = 17.dp.toPx(),
            center = centre,
            style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))),
        )
        drawCircle(Color.White, radius = 5.dp.toPx(), center = centre)
        drawCircle(Play, radius = 5.dp.toPx(), center = Offset(centre.x + 14.dp.toPx(), centre.y - 10.dp.toPx()))
    }
}

/** Reverb's mark: a sound and the walls it comes back from. */
@Composable
private fun RoomIcon() {
    Canvas(Modifier.size(44.dp)) {
        val unit = size.width / 44f
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        listOf(11f to Color.White, 17f to InkMuted, 23f to Color(0xFF5C5C64)).forEach { (radius, colour) ->
            drawArc(
                colour,
                startAngle = 135f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset((26 - radius) * unit, (22 - radius) * unit),
                size = Size(2 * radius * unit, 2 * radius * unit),
                style = stroke,
            )
        }
        drawRect(Play, Offset(20 * unit, 16 * unit), Size(12 * unit, 12 * unit))
    }
}
