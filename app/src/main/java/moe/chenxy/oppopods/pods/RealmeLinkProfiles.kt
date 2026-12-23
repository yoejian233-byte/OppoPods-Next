package moe.chenxy.oppopods.pods

import moe.chenxy.melody.core.session.RfcommMelodyTransport
import java.util.Locale

/**
 * The bundled HeyMelody list delegates these products to realme Link.
 * The seven explicit profiles use Link's OPOv1 selectors, never an inferred
 * family default. Protocol references and limitations: tools/virtual-earbuds.md.
 */
internal object RealmeLinkProfiles {
    private const val LEFT_RIGHT = 0
    private const val NECKBAND = 1
    private const val BOTH_HELD = 4

    fun apply(base: ModelCapabilities): ModelCapabilities {
        if (!base.realmeLinkSupported) return base
        val compact = when (base.modelId) {
            "062812", "064412" -> true
            "065052", "065852", "050C12", "051412", "052052" -> false
            else -> return base
        }
        val neck = base.modelId.startsWith("05")
        val levels = base.modelId in setOf("051412", "052052")
        val anc = levels || base.modelId == "065852"
        val noise = if (anc) NoiseOptions(
            modeBits = mapOf(1 to 0, 2 to 3, 3 to 1),
            // Deep and the main ANC selector both mean bit 3.
            depthBits = if (levels) mapOf(5 to 5, 6 to 2, 7 to 4, 8 to 3) else emptyMap(),
        ) else NoiseOptions()
        val chinese = Locale.getDefault().language == "zh"
        val presets = when {
            compact && chinese -> listOf("均衡", "低音增强+", "明亮")
            compact -> listOf("Balanced", "Bass Boost+", "Bright")
            chinese -> listOf("自然均衡", "低音增强", "清晰人声", "清晰低音")
            else -> listOf("Nature Balance", "Bass Boost", "Clear Vocals", "Clear Bass")
        }
        val controls = with(GestureFunctionCodec) {
            val common = BIT_PLAY_PAUSE or BIT_PREV_TRACK or BIT_NEXT_TRACK or BIT_VOICE_ASSISTANT or BIT_NONE
            val normal = common or BIT_VOLUME_UP or BIT_VOLUME_DOWN
            fun key(action: Int, mask: Int, target: Int) = ControlActionCapability(
                action = action, supportMask = mask, realmeTarget = target,
                showEar = if (target == LEFT_RIGHT) 0 else 1,
            )
            if (neck) (1..4).map { key(it, common or BIT_GAME_MODE, NECKBAND) }
            else listOf(
                key(2, normal, LEFT_RIGHT),
                key(3, if (anc) normal or BIT_GAME_MODE else normal, LEFT_RIGHT),
                key(4, if (anc) BIT_NOISE_CONTROL or BIT_VOLUME_UP or BIT_VOLUME_DOWN or
                    BIT_VOICE_ASSISTANT or BIT_GAME_MODE or BIT_NONE else normal, LEFT_RIGHT),
                key(4, BIT_GAME_MODE or BIT_NONE, BOTH_HELD),
            )
        }
        return base.copy(
            rfcommUuid = if (compact) base.rfcommUuid else RfcommMelodyTransport.UUID_SPP_STANDARD.toString(),
            control = ControlCapability(
                actions = controls, noise = noise,
                ancCycleModes = if (anc) listOf(
                    AncModeCapability(1, 0), AncModeCapability(5, 3), AncModeCapability(2, 1),
                ) else emptyList(),
            ),
            tier1 = base.tier1.copy(
                linkAudio = when {
                    levels -> LinkAudio.ANC_NECK
                    neck -> LinkAudio.NECK
                    else -> LinkAudio.TWS
                },
                bassEngineSupported = neck,
            ),
            ancSupported = anc, legacyAnc = false, spatialSoundSwitchSupported = levels,
            gameModeSupported = true, gameModeFeatureId = GameModeFeature.LOW_LATENCY,
            dualDeviceSupported = !compact,
            eqPresets = presets.mapIndexed { id, name -> EqPresetInfo(id, name) },
            customEqSupported = !compact,
            customEqFrequencies = if (compact) emptyList() else EqDefaults.FREQUENCIES,
            customEqMaxPresets = if (compact) 0 else 3,
        )
    }

    fun vendorQuery(control: ControlCapability): ByteArray? =
        if (control.actions.any { it.realmeTarget != null }) byteArrayOf(0x9a.toByte(), 7) else null

    // 0108 lists the available function selectors. It is not an assignment.
    fun keyQuery(control: ControlCapability): ByteArray =
        if (control.actions.any { it.realmeTarget != null })
            byteArrayOf(14, 1, 3, 4, 5, 6, 11, 12, 8, 13, 17, 31, 26, 27, 0)
        else byteArrayOf()

    fun permits(control: ControlCapability, entries: List<KeyFunctionEntry>): Boolean {
        if (entries.isEmpty() || entries.size > 60 || control.actions.isEmpty()) return false
        if (control.actions.none { it.realmeTarget != null }) return true
        val seen = mutableSetOf<Pair<Int, Int>>()
        return entries.all { entry ->
            entry.deviceButton == 1 && seen.add(entry.deviceType to entry.buttonAction) &&
                control.actions.any { key ->
                    key.action == entry.buttonAction && key.matchesRealmeTarget(entry.deviceType) &&
                        GestureFunctionCodec.extractSupportedBits(key.supportMask).any {
                            GestureFunctionCodec.bitmaskToWire(it) == entry.function
                        }
                }
        }
    }
}
