package moe.chenxy.oppopods.utils

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Remote-camera shutter used by the `clickTakePic` earbud gesture.
 *
 * The buds only send a `0x0502` request; they cannot press a camera button on the phone.
 * On a rooted HyperOS device the most universal implementation is to bring the camera to the
 * front and inject KEYCODE_VOLUME_DOWN while it has focus.
 * Without root the camera can be opened, but no shutter key can be injected: the legacy
 * CAMERA_BUTTON broadcast is system-protected and is not a usable fallback. The UI surfaces
 * that limitation instead of pretending the shot was taken.
 */
object CameraShutter {
    private const val TAG = "OppoPods-CameraShutter"

    private val capturing = AtomicBoolean(false)

    fun capture(context: Context): Boolean {
        if (!capturing.compareAndSet(false, true)) return false
        return try {
            captureWithRoot() ?: captureWithoutRoot(context)
        } finally {
            capturing.set(false)
        }
    }

    private fun captureWithRoot(): Boolean? {
        // Check focus again immediately before injecting the key. A fixed delay on a cold
        // camera launch can send it to the app that was previously open.
        val command = """
            component=${'$'}(cmd package resolve-activity --brief -a android.media.action.STILL_IMAGE_CAMERA 2>/dev/null | tail -n 1)
            camera=${'$'}{component%%/*}
            case "${'$'}component" in
                android/*|com.android.internal.app.*|*ResolverActivity|*ChooserActivity) echo chooser; exit 0 ;;
                */*) ;;
                *) echo unavailable; exit 0 ;;
            esac
            camera_has_focus() {
                focus=${'$'}(dumpsys window windows | awk -F/ '/mCurrentFocus=/ {n=split(${'$'}1, words, " "); print words[n]; exit}')
                [ "${'$'}focus" = "${'$'}camera" ]
            }
            if ! camera_has_focus; then
                am start -a android.media.action.STILL_IMAGE_CAMERA >/dev/null 2>&1
                for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
                    if camera_has_focus; then
                        sleep 0.3
                        break
                    fi
                    sleep 0.3
                done
            fi
            if camera_has_focus && input keyevent KEYCODE_VOLUME_DOWN; then
                echo shutter_sent
            else
                echo camera_not_focused
            fi
        """.trimIndent()
        val result = RootManager.runRootText(command)?.trim()?.lineSequence()?.lastOrNull() ?: return null
        return when (result) {
            "shutter_sent" -> {
                Log.i(TAG, "camera shutter injected (root)")
                true
            }
            "chooser", "unavailable" -> null
            else -> {
                Log.w(TAG, "camera shutter skipped because the camera was not ready")
                false
            }
        }
    }

    private fun captureWithoutRoot(context: Context): Boolean {
        val launch = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { context.startActivity(launch) }
            .onFailure { Log.w(TAG, "camera launch failed", it) }
        Log.w(TAG, "camera opened without root; shutter key cannot be injected")
        return false
    }
}
