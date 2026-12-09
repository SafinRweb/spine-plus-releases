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
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Visual.entries.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { each ->
                                    val chosen = each == visual
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 72.dp)
                                            .background(if (chosen) Play else Color(0xFF2A2A2F))
                                            .selectable(selected = chosen, role = Role.RadioButton) {
                                                feel.tap()
                                                onVisual(each)
                                            }
                                            .padding(7.dp),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Canvas(Modifier.size(28.dp)) { visualIcon(each, chosen) }
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = each.label,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Visuals show above the title in the layout with a bar across the screen. You can switch to it in Settings, under Now playing.",
                        color = InkMuted,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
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

/** A small drawing of each visual for its tile. */
private fun DrawScope.visualIcon(visual: Visual, chosen: Boolean) {
    val u = size.width / 40f
    val blue = if (chosen) Color.White else Play
    val white = if (chosen) Color.White.copy(alpha = 0.6f) else Color.White
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    when (visual) {
        Visual.Off -> drawRect(InkMuted, p(6f, 6f), Size(28 * u, 28 * u), style = Stroke(2 * u))
        Visual.Ridges -> {
            for ((index, base) in listOf(14f, 23f, 32f).withIndex()) {
                val path = Path().apply {
                    moveTo(2 * u, base * u)
                    lineTo(12 * u, base * u)
                    lineTo(16 * u, (base - 8) * u)
                    lineTo(20 * u, base * u)
                    lineTo(38 * u, base * u)
                }
                drawPath(path, if (index == 2) blue else white, style = Stroke(2 * u))
            }
        }
        Visual.Sand -> {
            drawRect(Color(0xFF18181C), p(3f, 3f), Size(34 * u, 34 * u))
            for (k in 0..16) {
                val t = k / 16f
                drawRect(white, p(3f + 34 * t, 20f + 10 * sin(t * 2 * PI.toFloat())), Size(1.6f * u, 1.6f * u))
                drawRect(white, p(20f + 10 * sin(t * 2 * PI.toFloat()), 3f + 34 * t), Size(1.6f * u, 1.6f * u))
            }
        }
        Visual.Ribbon -> {
            val top = Path().apply {
                moveTo(2 * u, 12 * u)
                cubicTo(12 * u, 12 * u, 14 * u, 28 * u, 20 * u, 28 * u)
                cubicTo(26 * u, 28 * u, 28 * u, 12 * u, 38 * u, 12 * u)
                lineTo(38 * u, 20 * u)
                cubicTo(28 * u, 20 * u, 26 * u, 36 * u, 20 * u, 36 * u)
                cubicTo(14 * u, 36 * u, 12 * u, 20 * u, 2 * u, 20 * u)
                close()
            }
            drawPath(top, blue)
        }
        Visual.Mirror -> {
            drawCircle(InkLine, 17 * u, p(20f, 20f), style = Stroke(2 * u))
            for (k in 0 until 6) {
                val a = k * PI.toFloat() / 3
                val tip = p(20f + 15 * cos(a), 20f + 15 * sin(a))
                val side = p(20f + 9 * cos(a + 0.5f), 20f + 9 * sin(a + 0.5f))
                val path = Path().apply {
                    moveTo(20 * u, 20 * u)
                    lineTo(tip.x, tip.y)
                    lineTo(side.x, side.y)
                    close()
                }
                drawPath(path, if (k % 2 == 0) blue else white)
            }
        }
        Visual.Flow -> {
            for (k in 0 until 12) {
                val a = k * PI.toFloat() / 6
                val r = if (k % 2 == 0) 8f else 15f
                val centre = p(20f + r * cos(a), 20f + r * sin(a))
                val along = Offset(-sin(a), cos(a)) * (3 * u)
                drawLine(if (r < 10) blue else white, centre - along, centre + along, 2 * u, StrokeCap.Round)
            }
        }
        Visual.Smoke -> {
            for ((index, x) in listOf(14f, 26f).withIndex()) {
                for (k in 0..4) {
                    val c = p(x + 4 * sin(k * 1.3f + index), 34f - k * 7f)
                    drawCircle(lerp(blue, white, index.toFloat()).copy(alpha = 0.45f), (4f + k) * u, c)
                }
            }
        }
    }
}
