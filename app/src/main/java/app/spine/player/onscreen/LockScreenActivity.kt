package app.spine.player.onscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.spine.player.playback.PlaybackService
import app.spine.player.ui.RingVisual
import app.spine.player.ui.UiSettings
import app.spine.player.ui.Visual
import app.spine.player.ui.rememberVisual
import app.spine.player.ui.theme.BarlowCondensed
import app.spine.player.ui.theme.Barlow
import app.spine.player.ui.theme.Play
import app.spine.player.ui.visualColours
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Date

/**
 * Now playing in front of the lock screen: the time, the visual, the song and its controls.
 * Put there by [OnScreenDisplay] when the phone is locked while a song plays. A swipe up
 * asks for the phone to be unlocked; unlocking any other way closes it too. It shows only
 * this screen: the rest of the app still needs the phone unlocked.
 */
class LockScreenActivity : ComponentActivity() {

    companion object {
        private val _showing = MutableStateFlow(false)

        /** True while it is on screen, so the display over other apps keeps away. */
        val showing: StateFlow<Boolean> = _showing.asStateFlow()

        private const val EXTRA_WAKE = "wake"

        @Volatile
        private var hiddenAt = 0L

        /** On screen now, or until a moment ago: the power button was pressed on the page itself. */
        fun wasJustShowing(): Boolean = _showing.value || android.os.SystemClock.elapsedRealtime() - hiddenAt < 1500

        /**
         * Puts the page in front of the lock screen. With [wake], it also turns the screen
         * back on, so locking the phone during a song brings the page up straight away.
         */
        fun start(context: Context, wake: Boolean) {
            val intent = Intent(context, LockScreenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(EXTRA_WAKE, wake)
            runCatching { context.startActivity(intent) }
        }
    }

    private class Song(val title: String, val artist: String, val playing: Boolean, val positionMs: Long, val durationMs: Long)

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var song by mutableStateOf(Song("", "", false, 0, 0))

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        wakeIfAsked(intent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Puts the saved colours in the palette, if the app itself has not run yet.
        val settings = UiSettings.get(this)
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), RECEIVER_NOT_EXPORTED)
        future = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .buildAsync()
            .also { built ->
                built.addListener({
                    controller = runCatching { built.get() }.getOrNull()?.also { it.addListener(listener) }
                    refresh()
                }, MoreExecutors.directExecutor())
            }
        setContent {
            val visual by settings.visual.collectAsState()
            LockScreen(
                visual = if (visual == Visual.Off) Visual.Ring else visual,
                song = song,
                tick = ::refresh,
                onPrevious = { controller?.seekToPrevious() },
                onPlayPause = { controller?.run { if (isPlaying) pause() else play() } },
                onNext = { controller?.seekToNext() },
                onUnlock = ::unlock,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wakeIfAsked(intent)
    }

    private fun wakeIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_WAKE, false) != true) return
        setTurnScreenOn(true)
        // Only this once: waking the phone later is the user's own doing.
        window.decorView.postDelayed({ setTurnScreenOn(false) }, 2000)
    }

    override fun onStart() {
        super.onStart()
        _showing.value = true
    }

    override fun onResume() {
        super.onResume()
        // Woken before the phone locked itself: there is no lock screen to stand in front of.
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power.isInteractive && !keyguard.isKeyguardLocked) finish()
    }

    override fun onStop() {
        super.onStop()
        _showing.value = false
        hiddenAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlocked) }
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    private fun refresh() {
        val player = controller ?: return
        val meta = player.mediaMetadata
        song = Song(
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            playing = player.isPlaying,
            positionMs = player.currentPosition,
            durationMs = player.duration.coerceAtLeast(0),
        )
    }

    private fun unlock() {
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = finish()
            },
        )
    }

    @Composable
    private fun LockScreen(
        visual: Visual,
        song: Song,
        tick: () -> Unit,
        onPrevious: () -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onUnlock: () -> Unit,
    ) {
        val moving = rememberVisual(visual, visualColours(Play))
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                now = System.currentTimeMillis()
                tick()
                delay(500)
            }
        }
        // While the song plays the page stays on screen; paused, the screen goes off as usual.
        LaunchedEffect(song.playing) {
            if (song.playing) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        val time = DateFormat.getTimeFormat(this).format(Date(now))
        val date = DateFormat.format("EEEE d MMMM", now).toString()
        var dragged = 0f
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(Color(0xFF0B0B0D))
                    moving?.run { behind() }
                }
                .drawWithContent {
                    drawContent()
                    moving?.run { over() }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragged = 0f },
                        onVerticalDrag = { _, amount -> dragged += amount },
                        onDragEnd = { if (dragged < -120.dp.toPx()) onUnlock() },
                    )
                }
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                if (visual == Visual.Ring && moving != null) {
                    Box(Modifier.fillMaxWidth().height(340.dp), contentAlignment = Alignment.Center) {
                        RingVisual(moving, Modifier.fillMaxSize())
                        Text(time, color = Color.White, fontFamily = BarlowCondensed, fontWeight = FontWeight.Bold, fontSize = 58.sp)
                    }
                } else {
                    Spacer(Modifier.height(48.dp))
                    Text(
                        time,
                        modifier = Modifier.fillMaxWidth(),
                        color = Color.White,
                        fontFamily = BarlowCondensed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 96.sp,
                        lineHeight = 96.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                Text(
                    date,
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFFC9CCD6),
                    fontFamily = Barlow,
                    fontSize = 16.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    song.title,
                    color = Color.White,
                    fontFamily = BarlowCondensed,
                    fontWeight = FontWeight.Bold,
                    fontSize = 40.sp,
                    lineHeight = 42.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(song.artist, color = Color.White, fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                Spacer(Modifier.height(16.dp))
                val progress = if (song.durationMs > 0) (song.positionMs.toFloat() / song.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxWidth(progress).height(4.dp).background(Color.White))
                }
                Spacer(Modifier.height(24.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ControlButton("Previous", onPrevious) { previousIcon() }
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(onClick = onPlayPause)
                            .semantics { contentDescription = if (song.playing) "Pause" else "Play" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(28.dp)) { if (song.playing) pauseIcon() else playIcon() }
                    }
                    ControlButton("Next", onNext) { nextIcon() }
                }
                Spacer(Modifier.height(28.dp))
                Text(
                    "Swipe up to unlock",
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onUnlock),
                    color = Color(0xFFC9CCD6),
                    fontFamily = Barlow,
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }

    @Composable
    private fun ControlButton(label: String, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(28.dp), onDraw = icon)
        }
    }
}

private fun DrawScope.playIcon() {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.25f, w * 0.15f); lineTo(w * 0.85f, w * 0.5f); lineTo(w * 0.25f, w * 0.85f); close() }, Color(0xFF111113))
}

private fun DrawScope.pauseIcon() {
    val w = size.width
    drawRect(Color(0xFF111113), Offset(w * 0.22f, w * 0.15f), androidx.compose.ui.geometry.Size(w * 0.18f, w * 0.7f))
    drawRect(Color(0xFF111113), Offset(w * 0.6f, w * 0.15f), androidx.compose.ui.geometry.Size(w * 0.18f, w * 0.7f))
}

private fun DrawScope.previousIcon() {
    val w = size.width
    drawRect(Color.White, Offset(w * 0.15f, w * 0.18f), androidx.compose.ui.geometry.Size(w * 0.1f, w * 0.64f))
    drawPath(Path().apply { moveTo(w * 0.85f, w * 0.18f); lineTo(w * 0.3f, w * 0.5f); lineTo(w * 0.85f, w * 0.82f); close() }, Color.White)
}

private fun DrawScope.nextIcon() {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.15f, w * 0.18f); lineTo(w * 0.7f, w * 0.5f); lineTo(w * 0.15f, w * 0.82f); close() }, Color.White)
    drawRect(Color.White, Offset(w * 0.75f, w * 0.18f), androidx.compose.ui.geometry.Size(w * 0.1f, w * 0.64f))
}
