package app.spine.player.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.spine.player.onscreen.canShowOnScreen
import app.spine.player.ui.components.SpineSwitch
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spine.player.ui.components.rememberFeel
import app.spine.player.ui.theme.BarlowCondensed
import app.spine.player.ui.theme.InkLine
import app.spine.player.ui.theme.InkMuted
import app.spine.player.ui.theme.InkRaised
import app.spine.player.ui.theme.Play
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Look sheet, opened from Now playing: a visual that moves with the music, in the
 * Play colour, and the user's own picture behind the song or its album.
 */
@Composable
fun LookSheet(
    open: Boolean,
    visual: Visual,
    onVisual: (Visual) -> Unit,
    onScreen: Boolean,
    onOnScreen: (Boolean) -> Unit,
    /** False for something not from the library, such as a downloaded video: no picture then. */
    canHavePicture: Boolean,
    hasAlbum: Boolean,
    backdrop: Backdrop?,
    onChoose: (Uri) -> Unit,
    onRemove: () -> Unit,
    onForAlbum: (Boolean) -> Unit,
    onDim: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    BackHandler(enabled = open, onBack = onDismiss)
    val feel = rememberFeel()
    val context = LocalContext.current
    // Checked again on coming back from Android's settings, where it is allowed.
    var allowed by remember { mutableStateOf(canShowOnScreen(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = canShowOnScreen(context)
        onPauseOrDispose { }
    }
    val askToAllow = {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)),
        )
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onChoose(uri)
    }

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
                    .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "LOOK",
                    color = Color.White,
                    fontFamily = BarlowCondensed,
                    fontSize = 36.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold,
                )

                SheetLabel("VISUALS")
                Text(
                    text = "In your Play colour. Aura and Edge in either layout; Ring with the bar across the screen.",
                    color = InkMuted,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
                ChoiceTiles(Visual.entries, visual, { it.label }, { each, chosen -> visualIcon(each, chosen) }) {
                    feel.tap()
                    onVisual(it)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (onScreen && !allowed) askToAllow() else onOnScreen(!onScreen)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(text = "On screen", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (onScreen && !allowed) {
                                "Tap to let Spine+ show over other apps in Android's settings, then come back."
                            } else {
                                "Edge round the screen while you use other apps, and your visual on the lock screen while a song plays."
                            },
                            color = if (onScreen && !allowed) Color.White else InkMuted,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    SpineSwitch(
                        checked = onScreen,
                        onCheckedChange = { on ->
                            onOnScreen(on)
                            if (on && !allowed) askToAllow()
                        },
                        label = "On screen",
                        onInk = true,
                    )
                }

                SheetLabel("BACKGROUND", Modifier.padding(top = 6.dp))
                if (!canHavePicture) {
                    Text(
                        text = "A picture can go behind songs from your library.",
                        color = InkMuted,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val thumb by rememberBackdropImage(backdrop?.file)
                        Box(Modifier.size(56.dp).background(Color(0xFF2A2A2F))) {
                            thumb?.let {
                                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(text = "Your picture", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "Behind this song on Now playing, in either layout. It stays on this phone.",
                                color = InkMuted,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SheetButton(
                            text = if (backdrop == null) "Choose a picture" else "Change picture",
                            filled = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        if (backdrop != null) {
                            SheetButton(text = "Remove", filled = false, modifier = Modifier.weight(1f)) {
                                feel.tap()
                                onRemove()
                            }
                        }
                    }
                    if (backdrop != null) {
                        if (hasAlbum) {
                            LabelledChips(
                                label = "For",
                                choices = listOf(false, true),
                                chosen = backdrop.forAlbum,
                                name = { if (it) "Whole album" else "This song" },
                                onPick = onForAlbum,
                            )
                        }
                        AmountBar(label = "Dim", value = backdrop.dim, onValue = onDim)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = InkMuted,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
    )
}

@Composable
private fun SheetButton(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .background(if (filled) Play else Color.White.copy(alpha = 0.07f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Choices as tiles, four to a row, each a small drawing over its name. */
@Composable
private fun <T> ChoiceTiles(
    choices: List<T>,
    chosen: T,
    label: (T) -> String,
    icon: DrawScope.(T, Boolean) -> Unit,
    onChoose: (T) -> Unit,
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { each ->
                    val on = each == chosen
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 72.dp)
                            .background(if (on) Play else Color(0xFF2A2A2F))
                            .selectable(selected = on, role = Role.RadioButton) { onChoose(each) }
                            .padding(7.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Canvas(Modifier.size(28.dp)) { icon(each, on) }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = label(each),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A small drawing of each visual for its tile, in the visuals' own colours. */
private fun DrawScope.visualIcon(visual: Visual, chosen: Boolean) {
    val u = size.width / 40f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    // On the chosen tile, which is Play coloured, the deepest of them would not show.
    val sample = visualColours(if (chosen) lerp(Play, Color.White, 0.3f) else Play)
    val (deep, light, pale) = sample
    when (visual) {
        Visual.Off -> drawRect(InkMuted, p(6f, 6f), Size(28 * u, 28 * u), style = Stroke(2 * u))
        Visual.Aura -> {
            listOf(p(14f, 14f) to deep, p(26f, 20f) to light, p(16f, 28f) to pale).forEach { (centre, colour) ->
                drawCircle(Brush.radialGradient(listOf(colour, colour.copy(alpha = 0f)), centre, 13 * u), 13 * u, centre)
            }
        }
        Visual.Ring -> {
            for (i in 0 until 16) {
                val angle = i * PI.toFloat() / 8
                val outer = if (i % 2 == 0) 18f else 15f
                drawLine(
                    sample[i % 3],
                    p(20f + 11f * sin(angle), 20f + 11f * cos(angle)),
                    p(20f + outer * sin(angle), 20f + outer * cos(angle)),
                    2.2f * u,
                )
            }
            drawCircle(if (chosen) Color.White else light, 8 * u, p(20f, 20f))
        }
        Visual.Edge -> {
            drawRect(if (chosen) Color.White.copy(alpha = 0.5f) else InkLine, p(4f, 4f), Size(32 * u, 32 * u), style = Stroke(2 * u))
            listOf(8f to 26f, 13f to 30f, 18f to 24f, 23f to 31f, 28f to 27f, 33f to 32f).forEachIndexed { i, (x, top) ->
                drawLine(sample[i % 3], p(x, 36f), p(x, top), 3 * u)
            }
            listOf(10f to 31f, 16f to 29f, 22f to 32f, 28f to 30f).forEachIndexed { i, (y, end) ->
                drawLine(sample[(i + 1) % 3], p(36f, y), p(end, y), 3 * u)
            }
        }
    }
}
