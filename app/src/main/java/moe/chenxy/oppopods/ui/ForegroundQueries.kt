package moe.chenxy.oppopods.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

// A composition may outlive its visible screen. Keep command acknowledgements
// registered, but cancel periodic reads as soon as the screen loses RESUMED.
@Composable
internal fun ForegroundEffect(vararg keys: Any?, block: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { block() }
    }
}

// Merge a card entry and a tab/resume refresh on the main thread. Always allow
// a different target, including a list request, and the first request on resume.
internal class ForegroundQueries {
    private var previousAddress: String? = null
    private var previousTime: Long? = null

    fun pause() {
        previousTime = null
    }

    fun allow(address: String?, now: Long): Boolean {
        val last = previousTime
        if (last != null && previousAddress.equals(address, ignoreCase = true) && now - last in 0L..299L) {
            return false
        }
        previousAddress = address
        previousTime = now
        return true
    }
}
