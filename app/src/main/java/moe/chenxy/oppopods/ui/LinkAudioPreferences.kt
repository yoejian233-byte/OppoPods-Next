package moe.chenxy.oppopods.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.pods.LinkAudio
import moe.chenxy.oppopods.pods.LinkAudioState
import moe.chenxy.oppopods.pods.Tier1FeatureId
import moe.chenxy.oppopods.ui.components.AppearanceItemMargin
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlin.math.roundToInt

@Composable
internal fun LinkAudioPreferences(
    profile: LinkAudio,
    state: LinkAudioState,
    enabled: Boolean,
    setSound: (Int, Int) -> Unit,
    setSwitch: (Int, Boolean) -> Unit,
) {
    for (id in listOf(LinkAudio.WIND, Tier1FeatureId.VOCAL_ENHANCE)) {
        val value = state.switches[id] ?: continue
        if (id !in profile.switches) continue
        val wind = id == LinkAudio.WIND
        SwitchPreference(
            title = stringResource(if (wind) R.string.link_wind else R.string.vocal_enhance_title),
            summary = stringResource(if (wind) R.string.link_wind_summary else R.string.vocal_enhance_summary),
            enabled = enabled, checked = value, onCheckedChange = { setSwitch(id, it) },
        )
    }
    state.enhanced?.let { value ->
        SwitchPreference(
            title = stringResource(R.string.link_enhance),
            summary = stringResource(R.string.link_enhance_summary),
            enabled = enabled, checked = value,
            onCheckedChange = { setSound(0, if (it) 1 else 0) },
        )
    }
    if (state.levels.size != profile.bands) return
    for (band in 1..profile.bands) {
        val level = state.levels[band] ?: continue
        val title = when {
            profile.bands == 1 -> R.string.link_bass
            band == 1 -> R.string.link_lows
            band == 2 -> R.string.link_mids
            else -> R.string.link_highs
        }
        val now = level.currentValue
        val label = if (now > 0) "+$now" else now.toString()
        SliderPreference(
            title = stringResource(title),
            value = now.toFloat(), valueText = label,
            valueRange = level.minValue.toFloat()..level.maxValue.toFloat(),
            steps = level.maxValue - level.minValue - 1,
            enabled = enabled, insideMargin = AppearanceItemMargin,
            onValueChange = { setSound(band, it.roundToInt()) },
        )
    }
}
