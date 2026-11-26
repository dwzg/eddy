package app.eddy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView

/** Whoever currently wants the volume keys: (up, isRepeat) -> consumed. */
object VolumeKeys {
    @Volatile var handler: ((up: Boolean, repeat: Boolean) -> Boolean)? = null
}

/**
 * Stand mode for a tuning screen: keeps the phone screen on and tells the view model to keep the
 * derailleur awake while this composable is shown.
 */
@Composable
fun StandMode(onEnter: () -> Unit, onLeave: () -> Unit) {
    val view = LocalView.current
    val enter by rememberUpdatedState(onEnter)
    val leave by rememberUpdatedState(onLeave)
    DisposableEffect(view) {
        view.keepScreenOn = true
        enter()
        onDispose {
            view.keepScreenOn = false
            leave()
        }
    }
}

/** Route the volume keys to [onKey] while this composable is shown. Return false to let the phone handle them. */
@Composable
fun VolumeKeyHandler(onKey: (up: Boolean, repeat: Boolean) -> Boolean) {
    val current by rememberUpdatedState(onKey)
    DisposableEffect(Unit) {
        val h: (Boolean, Boolean) -> Boolean = { up, repeat -> current(up, repeat) }
        VolumeKeys.handler = h
        onDispose { if (VolumeKeys.handler === h) VolumeKeys.handler = null }
    }
}
