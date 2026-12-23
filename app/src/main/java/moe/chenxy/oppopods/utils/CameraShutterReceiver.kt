package moe.chenxy.oppopods.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

/**
 * Receives the remote-shutter request from the Bluetooth process (the buds sent `0x0502`).
 * A short-lived thread performs the root key injection; goAsync keeps the process alive
 * long enough for it to finish.
 */
class CameraShutterReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != OppoPodsAction.ACTION_PODS_CAMERA_SHUTTER_TRIGGER) return
        val pending = goAsync()
        Thread({
            try {
                CameraShutter.capture(context.applicationContext)
            } finally {
                pending.finish()
            }
        }, "OppoPods-CameraShutter").start()
    }
}
