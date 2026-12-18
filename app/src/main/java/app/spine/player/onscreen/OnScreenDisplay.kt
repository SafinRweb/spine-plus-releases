package app.spine.player.onscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.media3.common.Player
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.spine.player.ui.UiSettings
import app.spine.player.ui.Visual
import app.spine.player.ui.rememberVisual
import app.spine.player.ui.theme.Play
import app.spine.player.ui.visualColours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Whether the app's own screen is in front: the display over other apps stays away then. */
object AppInFront {
    private val _now = MutableStateFlow(false)
    val now: StateFlow<Boolean> = _now.asStateFlow()

    fun set(inFront: Boolean) {
        _now.value = inFront
    }
}

/** Whether Android lets the app show over other apps and the lock screen. */
fun canShowOnScreen(context: Context): Boolean = Settings.canDrawOverlays(context)

/**
 * The on-screen display, run by the playback service while it lives, if the user switched
 * it on and Android allows it:
 *
 * - Over other apps: the Edge bars round the screen while a song plays and the app is not
 *   in front. They let every touch through to the app underneath.
 * - On the lock screen: locking the phone while a song plays puts [LockScreenActivity] in
 *   front of the lock screen, so the visual and the controls are there when the phone wakes.
 */
class OnScreenDisplay(private val context: Context, private val player: Player) {
    private val settings = UiSettings.get(context)
    private val windows = context.getSystemService(WindowManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // The screen on and unlocked: the only time the bars are seen.
    private val inUse = MutableStateFlow(power.isInteractive && !keyguard.isKeyguardLocked)
    private val playing = MutableStateFlow(player.isPlaying)
    private var overlay: Overlay? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    inUse.value = false
                    if (settings.onScreen.value && player.isPlaying && canShowOnScreen(context)) {
                        // Locked from the page itself: the user wants the screen off this time.
                        LockScreenActivity.start(context, wake = !LockScreenActivity.wasJustShowing())
                    }
                }
                Intent.ACTION_SCREEN_ON -> inUse.value = !keyguard.isKeyguardLocked
                Intent.ACTION_USER_PRESENT -> inUse.value = true
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing.value = isPlaying
        }
    }

    fun start() {
        player.addListener(listener)
        ContextCompat.registerReceiver(
            context,
            screen,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            combine(settings.onScreen, playing, inUse, AppInFront.now, LockScreenActivity.showing) { on, play, used, inFront, lockScreen ->
                on && play && used && !inFront && !lockScreen
            }.collect { wanted -> if (wanted) showOverlay() else hideOverlay() }
        }
    }

    fun stop() {
        scope.cancel()
        player.removeListener(listener)
        runCatching { context.unregisterReceiver(screen) }
        hideOverlay()
    }

    private fun showOverlay() {
        if (overlay != null || !canShowOnScreen(context)) return
        overlay = Overlay(context, windows).also { it.show() }
    }

    private fun hideOverlay() {
        overlay?.hide()
        overlay = null
    }
}

/** The window over other apps: the Edge bars, drawn round the whole screen. */
private class Overlay(private val context: Context, private val windows: WindowManager) : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    private var view: ComposeView? = null

    fun show() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        val compose = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@Overlay as LifecycleOwner)
            setViewTreeSavedStateRegistryOwner(this@Overlay)
            setContent {
                val moving = rememberVisual(Visual.Edge, visualColours(Play))
                Canvas(Modifier.fillMaxSize()) { moving?.run { over() } }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Android passes touches through another app's window only if it is this see-through or more.
            alpha = 0.8f
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "Spine+ Edge"
        }
        runCatching { windows.addView(compose, params) }.onSuccess { view = compose }
    }

    fun hide() {
        view?.let { runCatching { windows.removeView(it) } }
        view = null
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
