package app.spine.player.ui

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
 * The Look sheet, opened from Now playing: a visual that moves with the music (with the
 * bar layout), and the user's own picture behind the song or its album (with either).
 */
@Composable
fun LookSheet(
    open: Boolean,
    layout: PlayerLayout,
    visual: Visual,
    onVisual: (Visual) -> Unit,
    glow: ScreenGlow,
    onGlow: (ScreenGlow) -> Unit,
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
                if (layout == PlayerLayout.Bar) {
                    Text(
                        text = "Above the title, moving with the music.",
                        modifier = Modifier.padding(top = 0.dp),
                        color = InkMuted,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                    )
                    ChoiceTiles(Visual.entries, visual, { it.label }, { each, chosen -> visualIcon(each, chosen) }) {
                        feel.tap()
                        onVisual(it)
                    }
                } else {
                    Text(
                        text = "Visuals show above the title in the layout with a bar across the screen. You can switch to it in Settings, under Now playing.",
                        color = InkMuted,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                    )
                }

                SheetLabel("SCREEN GLOW", Modifier.padding(top = 6.dp))
                Text(
                    text = "Round the screen, in either layout, with or without a visual.",
                    color = InkMuted,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
                ChoiceTiles(ScreenGlow.entries, glow, { it.label }, { each, chosen -> glowIcon(each, chosen) }) {
                    feel.tap()
                    onGlow(it)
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

/** A small drawing of each screen glow for its tile. */
private fun DrawScope.glowIcon(glow: ScreenGlow, chosen: Boolean) {
    val u = size.width / 40f
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    val frame = if (chosen) Color.White.copy(alpha = 0.5f) else InkLine
    when (glow) {
        ScreenGlow.Off -> drawRect(InkMuted, p(6f, 6f), Size(28 * u, 28 * u), style = Stroke(2 * u))
        ScreenGlow.Bottom -> {
            drawRect(frame, p(4f, 4f), Size(32 * u, 32 * u), style = Stroke(2 * u))
            drawPath(
                Path().apply {
                    moveTo(4 * u, 36 * u); lineTo(4 * u, 28 * u)
                    cubicTo(12 * u, 22 * u, 20 * u, 30 * u, 28 * u, 24 * u)
                    cubicTo(32 * u, 21 * u, 34 * u, 23 * u, 36 * u, 22 * u)
                    lineTo(36 * u, 36 * u); close()
                },
                if (chosen) Color.White else Play,
            )
        }
        ScreenGlow.Corners -> {
            drawRect(frame, p(4f, 4f), Size(32 * u, 32 * u), style = Stroke(2 * u))
            drawCircle(Color(0xFF2B4BFF), 10 * u, p(4f, 36f))
            drawCircle(Color(0xFFFF4FA3), 10 * u, p(36f, 36f))
            drawCircle(Color(0xFF2EE6C5), 7 * u, p(4f, 4f))
            drawCircle(Color(0xFF2EE6C5), 7 * u, p(36f, 4f))
        }
        ScreenGlow.Shockwave -> {
            val orange = Color(0xFFFF7A3D)
            drawCircle(orange, 5 * u, p(20f, 20f), style = Stroke(3 * u))
            drawCircle(orange.copy(alpha = 0.6f), 11 * u, p(20f, 20f), style = Stroke(2 * u))
            drawCircle(Color.White.copy(alpha = 0.4f), 17 * u, p(20f, 20f), style = Stroke(1.5f * u))
        }
        ScreenGlow.Wash -> drawRect(
            Brush.linearGradient(listOf(Color(0xFF7B3DFF), Color(0xFFFF4FA3), Color(0xFFFF7A3D)), p(4f, 4f), p(36f, 36f)),
            p(4f, 4f),
            Size(32 * u, 32 * u),
        )
    }
}

/** A small drawing of each visual for its tile. */
private fun DrawScope.visualIcon(visual: Visual, chosen: Boolean) {
    val u = size.width / 40f
    val blue = if (chosen) Color.White else Play
    val white = if (chosen) Color.White.copy(alpha = 0.6f) else Color.White
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    when (visual) {
        Visual.Off -> drawRect(InkMuted, p(6f, 6f), Size(28 * u, 28 * u), style = Stroke(2 * u))
        Visual.Pads -> {
            val lit = listOf(Color.White, lerp(Play, Color.White, 0.45f), Play)
            for (row in 0 until 3) for (col in 0 until 3) {
                val on = col == row
                drawRect(if (on) (if (chosen) Color.White else lit[row]) else InkLine, p(3f + col * 12f, 3f + row * 12f), Size(10 * u, 10 * u))
            }
        }
        Visual.Heartbeat -> {
            val path = Path().apply {
                moveTo(2 * u, 22 * u)
                lineTo(12 * u, 22 * u); lineTo(15 * u, 18 * u); lineTo(18 * u, 22 * u)
                lineTo(22 * u, 22 * u); lineTo(25 * u, 28 * u); lineTo(29 * u, 6 * u)
                lineTo(33 * u, 32 * u); lineTo(36 * u, 22 * u)
            }
            drawPath(path, blue, style = Stroke(2.5f * u))
            drawCircle(white, 3 * u, p(36f, 22f))
        }
        Visual.Lights -> {
            drawPath(Path().apply { moveTo(8 * u, 38 * u); lineTo(2 * u, 4 * u); lineTo(14 * u, 4 * u); close() }, blue.copy(alpha = 0.9f))
            drawPath(Path().apply { moveTo(28 * u, 38 * u); lineTo(22 * u, 6 * u); lineTo(36 * u, 6 * u); close() }, white.copy(alpha = 0.8f))
        }
    }
}
