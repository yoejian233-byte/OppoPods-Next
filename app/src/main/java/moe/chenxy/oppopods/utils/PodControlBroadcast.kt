package moe.chenxy.oppopods.utils

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

internal fun Context.sendPodControl(intent: Intent) {
    val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
    sendBroadcast(intent.setPackage("com.android.bluetooth"), null, options.toBundle())
}

internal fun Intent.spatialHiResMessage(): Int? = when {
    getBooleanExtra(OppoPodsAction.EXTRA_SPATIAL_HI_RES_CONFLICT, false) -> R.string.spatial_hi_res_conflict
    getBooleanExtra(OppoPodsAction.EXTRA_SPATIAL_HI_RES_CHECKING, false) -> R.string.spatial_hi_res_wait
    else -> null
}
