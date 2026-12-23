package moe.chenxy.oppopods.hook.milink

import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.DeviceCapabilities

/** Visibility for an individual detail card. Global settings never grant model capabilities. */
internal data class MiLinkCardOptions(
    val anc: Boolean,
    val depths: List<Int>,
    val voicePassthrough: Boolean,
    val spatial: Boolean,
    val tracking: Boolean,
    val game: Boolean,
    val find: Boolean,
) {
    companion object {
        fun from(caps: DeviceCapabilities, enabled: Set<Int>): MiLinkCardOptions {
            val spatial = MiLinkDeviceStore.spatialPanelEnabled(caps, enabled)
            return MiLinkCardOptions(
                anc = caps.ancSupported,
                depths = if (caps.ancSupported) caps.control.noise.depths else emptyList(),
                voicePassthrough = caps.ancSupported && caps.control.noise.voicePassthrough,
                spatial = spatial,
                tracking = spatial && caps.spatialAudioSupported,
                game = caps.gameModeSupported && ConfigManager.MILINK_CARD_GAME_MODE in enabled,
                find = caps.tier1.findDeviceSupported,
            )
        }
    }
}
