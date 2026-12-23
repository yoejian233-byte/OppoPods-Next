package moe.chenxy.oppopods.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.pods.PersonalNoiseConst
import moe.chenxy.oppopods.pods.Tier1FeatureState
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearanceDetailScaffold
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PersonalNoisePage(
    contentPadding: PaddingValues,
    connected: Boolean,
    minFirmVersion: Int,
    state: Tier1FeatureState,
    onToggleEnabled: (Boolean) -> Unit,
    onStartCalibration: () -> Unit,
    onApplyExisting: () -> Unit,
    onCancelCalibration: () -> Unit,
    onBack: () -> Unit,
) {
    AppearanceDetailScaffold(
        title = stringResource(R.string.personal_noise_title),
        onBack = onBack,
        scrollBehavior = MiuixScrollBehavior(),
    ) { innerPadding ->
        if (!connected) {
            CalibrationUnavailable(innerPadding)
            return@AppearanceDetailScaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 12.dp)
                .padding(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppearanceCard {
                SwitchPreference(
                    title = stringResource(R.string.personal_noise_enable),
                    summary = stringResource(
                        if (state.personalNoiseExist == true) {
                            R.string.personal_noise_exist_true
                        } else {
                            R.string.personal_noise_exist_false
                        },
                    ),
                    checked = state.personalNoiseEnabled,
                    enabled = !state.personalNoiseMeasuring && (state.personalNoiseExist == true || state.personalNoiseEnabled),
                    onCheckedChange = onToggleEnabled,
                )
            }

            AppearanceCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.personal_noise_summary),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )

                    if (minFirmVersion > 0) {
                        Text(
                            text = stringResource(R.string.personal_noise_err_firmware, minFirmVersion),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }

                    val feedbackText = personalNoiseFeedbackMessage(state)
                    if (feedbackText != null) {
                        val isError = state.personalNoiseErrorCode != null ||
                            (state.personalNoiseResultCode != null && state.personalNoiseResultCode != PersonalNoiseConst.RESULT_SUCCESS)
                        Text(
                            text = feedbackText,
                            style = MiuixTheme.textStyles.body2,
                            color = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                        )
                    }

                    if (state.personalNoiseMeasuring) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            InfiniteProgressIndicator()
                            Text(
                                text = stringResource(R.string.personal_noise_measuring),
                                style = MiuixTheme.textStyles.body2,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        AppearanceButton(
                            text = stringResource(R.string.personal_noise_cancel),
                            onClick = onCancelCalibration,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColors(),
                        )
                    } else {
                        if (state.personalNoiseExist == true && !state.personalNoiseEnabled) {
                            AppearanceButton(
                                text = stringResource(R.string.personal_noise_apply_existing),
                                onClick = onApplyExisting,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        AppearanceButton(
                            text = stringResource(
                                if (state.personalNoiseExist == true) R.string.personal_noise_recalibrate else R.string.personal_noise_start,
                            ),
                            onClick = onStartCalibration,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun personalNoiseFeedbackMessage(state: Tier1FeatureState): String? {
    state.personalNoiseErrorCode?.let { err ->
        return when (err) {
            PersonalNoiseConst.ERROR_MULTI_DEVICE_BUSY, PersonalNoiseConst.RESULT_CALL_OR_MEDIA ->
                stringResource(R.string.personal_noise_err_audio)
            PersonalNoiseConst.ERROR_LOW_BATTERY ->
                stringResource(R.string.personal_noise_err_battery)
            else -> stringResource(R.string.personal_noise_err_quiet)
        }
    }
    return when (state.personalNoiseResultCode) {
        PersonalNoiseConst.RESULT_SUCCESS -> stringResource(R.string.personal_noise_success)
        PersonalNoiseConst.RESULT_TOO_QUIET -> stringResource(R.string.personal_noise_err_quiet)
        PersonalNoiseConst.RESULT_FIT_TIPS -> stringResource(R.string.personal_noise_err_fit)
        PersonalNoiseConst.RESULT_WINDY -> stringResource(R.string.personal_noise_err_windy)
        PersonalNoiseConst.RESULT_HEAD_MOTION -> stringResource(R.string.personal_noise_err_motion)
        PersonalNoiseConst.RESULT_CALL_OR_MEDIA -> stringResource(R.string.personal_noise_err_audio)
        else -> null
    }
}
