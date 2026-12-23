package moe.chenxy.oppopods.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.Settings
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.NavKey
import moe.chenxy.oppopods.OppoPodsApp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.bluetooth.EXTRA_ADDRESS
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.bluetooth.earphoneProfiles
import moe.chenxy.oppopods.bluetooth.isLeAudioOnly
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.bluetooth.queryConnectedEarphones
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.artwork.ui.rememberArtworkPicker
import moe.chenxy.oppopods.pods.CalibrationCommand
import moe.chenxy.oppopods.pods.CalibrationState
import moe.chenxy.oppopods.artwork.PodArtworkDownload
import moe.chenxy.oppopods.pods.KeyFunctionEntry
import moe.chenxy.oppopods.pods.NoiseControlMode
import moe.chenxy.oppopods.pods.EqDevicePreset
import moe.chenxy.oppopods.pods.PersonalNoiseConst
import moe.chenxy.oppopods.pods.Tier1FeatureId
import moe.chenxy.oppopods.pods.Tier1FeatureState
import moe.chenxy.oppopods.pods.WearState
import moe.chenxy.oppopods.pods.WearStatus
import moe.chenxy.oppopods.pods.detectDeviceCapabilities
import moe.chenxy.oppopods.pods.forFirmware
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceDialog
import moe.chenxy.oppopods.ui.components.FindDeviceDialog
import moe.chenxy.oppopods.ui.components.isAnyEarbudWearing
import moe.chenxy.oppopods.ui.components.isPhoneCallActive
import moe.chenxy.oppopods.ui.pages.AboutPage
import moe.chenxy.oppopods.ui.pages.ConnectionPopupSettingsPage
import moe.chenxy.oppopods.ui.popup.rememberConnectionPopupSettings
import moe.chenxy.oppopods.ui.pages.A2dpParametersPage
import moe.chenxy.oppopods.ui.pages.AudioProtocolLink
import moe.chenxy.oppopods.ui.pages.AudioProtocolPage
import moe.chenxy.oppopods.ui.pages.rememberProtocolControl
import moe.chenxy.oppopods.ui.pages.EqualizerPage
import moe.chenxy.oppopods.ui.pages.MoreEarphoneFeaturesPage
import moe.chenxy.oppopods.ui.pages.DualDevicesPage
import moe.chenxy.oppopods.ui.pages.RfcommDebugPage
import moe.chenxy.oppopods.ui.pages.DiagnosticsPage
import moe.chenxy.oppopods.ui.pages.ThemeSettingsPage
import moe.chenxy.oppopods.ui.pages.BehaviorSettingsPage
import moe.chenxy.oppopods.ui.pages.DeviceInterconnectionSettingsPage
import moe.chenxy.oppopods.ui.pages.MiscellaneousSettingsPage
import moe.chenxy.oppopods.ui.pages.SuperIslandSettingsPage
import moe.chenxy.oppopods.ui.pages.BlurEffectSettingsPage
import moe.chenxy.oppopods.ui.pages.WallpaperSettingsPage
import moe.chenxy.oppopods.ui.pages.LeAudioSettingsPage
import moe.chenxy.oppopods.utils.RootManager
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.sendPodControl
import moe.chenxy.oppopods.utils.spatialHiResMessage
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.ui.components.AppearanceDetailScaffold
import moe.chenxy.oppopods.ui.components.NavigationBackground
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Serializable
sealed interface Screen : NavKey {
    @Serializable
    data object Main : Screen
    @Serializable
    data object About : Screen
    @Serializable
    data object Theme : Screen
    @Serializable
    data object BehaviorSettings : Screen
    @Serializable
    data object DeviceInterconnectionSettings : Screen
    @Serializable
    data object MiscellaneousSettings : Screen
    @Serializable
    data object SuperIslandSettings : Screen
    @Serializable
    data class ConnectionPopupSettings(val startAtAppearance: Boolean = false) : Screen
    @Serializable
    data object BlurEffects : Screen
    @Serializable
    data object Wallpaper : Screen
    @Serializable
    data object LeAudio : Screen
    @Serializable
    data object Equalizer : Screen
    @Serializable
    data class MoreEarphoneFeatures(val address: String = "") : Screen
    @Serializable
    data class Protocol(val address: String) : Screen
    @Serializable
    data class A2dpParameters(val address: String, val name: String) : Screen
    @Serializable
    data class FitTest(val address: String) : Screen
    @Serializable
    data class Hearing(val address: String) : Screen
    @Serializable
    data class EarControl(val address: String) : Screen
    @Serializable
    data class PersonalNoise(val address: String) : Screen
    @Serializable
    data class DualDevices(val address: String) : Screen
    @Serializable
    data object Diagnostics : Screen
    @Serializable
    data object RfcommDebug : Screen
}

private const val LE_AUDIO_ADDRESSES_PREF = "le_audio_classic_addresses"
private const val ADDRESS_LOOKUP_WAIT_MS = 1_200L
private const val STARTUP_CONNECTION_WAIT_MS = 8_000L

private data class SpatialSwitchConfirmation(val address: String, val mode: Int)

@SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
@Composable
fun MainUI(
    backStack: NavBackStack,
    themeMode: MutableState<Int> = mutableStateOf(0),
    onThemeModeChange: (Int) -> Unit = {},
    accentMode: MutableState<Int> = mutableStateOf(0),
    onAccentModeChange: (Int) -> Unit = {},
    appLanguage: MutableState<Int> = mutableStateOf(AppLocale.SYSTEM),
    onAppLanguageChange: (Int) -> Unit = {},
    openEarphones: Boolean = false,
    openAddress: String? = null,
    onEarphonesOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var batterySnapshot by remember { mutableStateOf("" to BatteryParams()) }
    val wearStatus = remember { mutableStateOf(WearStatus()) }
    val ancMode = remember { mutableStateOf(NoiseControlMode.OFF) }
    /** Smart-mode current auto-applied NC level (LIGHT/MEDIUM/DEEP), or null. */
    val smartAncLevel = remember { mutableStateOf<NoiseControlMode?>(null) }
    val hookConnected = remember { mutableStateOf(false) }
    val gameMode = remember { mutableStateOf(false) }
    val transparencyVocalEnhancement = remember { mutableStateOf(false) }
    val dualDeviceConnection = remember { mutableStateOf(false) }
    val hiRes = remember { mutableStateOf<Boolean?>(null) }
    val sppYielded = remember { mutableStateOf(false) }
    val tabs = remember { MainTab.entries.toList() }
    var selectedTab by rememberSaveable {
        mutableStateOf(if (openEarphones) MainTab.Earphones else MainTab.Module)
    }
    var awaitingStartupDetails by rememberSaveable { mutableStateOf(!openEarphones) }
    var bluetoothState by remember { mutableStateOf(readBluetoothState(context)) }
    var xposedService by remember { mutableStateOf(OppoPodsApp.xposedService) }
    var earphonesPage by rememberSaveable { mutableStateOf(EarphonesPage.MyDevices) }
    var detailDeviceAddress by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPopupDetails by remember { mutableStateOf(false) }
    var pendingCardAddress by remember { mutableStateOf<String?>(null) }
    var cardEntry by rememberSaveable { mutableIntStateOf(0) }
    var showRestartScopeDialog by remember { mutableStateOf(false) }
    var spatialSwitchConfirmation by remember { mutableStateOf<SpatialSwitchConfirmation?>(null) }
    var latestFeedbackId by rememberSaveable { mutableStateOf<String?>(null) }
    var restartingScopes by remember { mutableStateOf(false) }
    var connection by remember { mutableStateOf(ConnectionFeedback()) }
    // The address below owns the single detail snapshot. Multiple rows can be connected.
    var connectedDeviceAddress by remember { mutableStateOf("") }
    var connectedEarphones by remember { mutableStateOf(ConnectedEarphones()) }
    var calibrationSnapshot by remember { mutableStateOf<Pair<String, CalibrationState?>>("" to null) }
    var lastBluetoothServiceAliveMs by remember { mutableStateOf(0L) }
    var bluetoothServiceResponsive by remember { mutableStateOf(false) }
    val pageBottomContentPadding = 28.dp
    // Auto game mode preference (persisted)
    val prefs = remember { context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE) }
    val popupSettings = rememberConnectionPopupSettings(prefs)
    val appConfig = remember { ConfigManager.refreshFromPrefs(prefs) }
    val autoGameMode = remember { mutableStateOf(appConfig.autoGameMode) }
    val autoSwitchAudioOutput = remember { mutableStateOf(appConfig.autoSwitchAudioOutput) }
    val milinkCardFeatures = remember { mutableStateOf(appConfig.milinkCardFeatures) }
    val desktopIconHidden = remember { mutableStateOf(isLauncherIconHidden(context)) }
    val logLevel = remember { mutableStateOf(appConfig.logLevel) }
    val fakeDeviceId = remember { mutableStateOf(appConfig.fakeDeviceId) }
    val islandMode = remember { mutableStateOf(appConfig.islandMode) }
    val forceHeadsetIcon = remember { mutableStateOf(appConfig.forceHeadsetIcon) }
    val leAudioConfig = remember { mutableStateOf(appConfig.leAudio) }
    val islandShowTimings = remember { mutableStateOf(appConfig.islandShowTimings) }
    var earphoneAddresses by remember(prefs) {
        mutableStateOf(EarphoneAddresses.decode(prefs.getStringSet(LE_AUDIO_ADDRESSES_PREF, emptySet()).orEmpty()))
    }
    val spatialAudioMode = remember {
        mutableStateOf(readSpatialAudioMode(prefs, earphoneAddresses, connectedDeviceAddress.ifBlank { detailDeviceAddress }))
    }
    var lastSpatialBroadcastAddress by remember { mutableStateOf("") }
    val eqPreset = remember { mutableStateOf(-1) }
    val eqDevicePresets = remember { mutableStateOf<List<EqDevicePreset>>(emptyList()) }
    val tier1State = remember { mutableStateOf(Tier1FeatureState()) }
    var showFindDeviceDialog by remember { mutableStateOf(false) }
    val earphonePrefs = remember { mutableStateOf(PodImagePrefs.load(prefs)) }
    var waitingForAddresses by remember { mutableStateOf(true) }
    val visibleEarphones = remember(earphonePrefs.value, earphoneAddresses) {
        PodImagePrefs.visibleEarphones(earphonePrefs.value, earphoneAddresses)
    }
    val artworkPicker = rememberArtworkPicker()
    val productId = remember { mutableStateOf<String?>(null) }
    var artworkColor by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PodImagePrefs.PREF_KEY_EARPHONES) earphonePrefs.value = PodImagePrefs.load(prefs)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val detailConnected = hookConnected.value && earphoneAddresses.same(connectedDeviceAddress, detailDeviceAddress)
    val detailDevice = visibleEarphones.firstOrNull { earphoneAddresses.same(it.address, detailDeviceAddress) }
    val displayBattery = batterySnapshot.second.takeIf {
        earphoneAddresses.same(batterySnapshot.first, connectedDeviceAddress)
    } ?: BatteryParams()
    val displayWearStatus = if (detailConnected) wearStatus.value else WearStatus()
    val displayAnc = if (detailConnected) ancMode.value else NoiseControlMode.OFF
    val displaySmartAncLevel = if (detailConnected) smartAncLevel.value else null
    val displayGameMode = if (detailConnected) gameMode.value else false
    val displayTransparencyVocalEnhancement = if (detailConnected) transparencyVocalEnhancement.value else false
    val displayDualDeviceConnection = if (detailConnected) dualDeviceConnection.value else false
    val displayTitle = detailDevice?.name.orEmpty()
    val displayCapabilities = detectDeviceCapabilities(
        context = context,
        deviceName = displayTitle,
        productId = productId.value.takeIf { earphoneAddresses.same(connectedDeviceAddress, detailDeviceAddress) },
    ).forFirmware(if (detailConnected) tier1State.value else Tier1FeatureState())

    // Filter the settings menu for the connected model, without clearing global
    // preferences used by another headset. No connection means all defaults are editable.
    val settingsDevice = when {
        detailConnected -> displayCapabilities
        hookConnected.value && !productId.value.isNullOrBlank() ->
            detectDeviceCapabilities(context, "", productId.value)
        else -> null
    }

    LaunchedEffect(detailDeviceAddress, hookConnected.value, connectedDeviceAddress, earphoneAddresses) {
        val targetMac = if (detailConnected) {
            connectedDeviceAddress
        } else {
            detailDeviceAddress ?: connectedDeviceAddress
        }
        if (targetMac.isNotBlank() && !earphoneAddresses.same(lastSpatialBroadcastAddress, targetMac)) {
            spatialAudioMode.value = readSpatialAudioMode(prefs, earphoneAddresses, targetMac)
        }
    }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        bluetoothState = readBluetoothState(context)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val foregroundQueries = remember(lifecycle) { ForegroundQueries() }
    fun refreshVisibleDevice(address: String?) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (!foregroundQueries.allow(address, SystemClock.elapsedRealtime())) return
        sendBluetoothModuleBroadcast(context, OppoPodsAction.ACTION_PODS_UI_INIT, address)
        sendBluetoothModuleBroadcast(context, OppoPodsAction.ACTION_REFRESH_STATUS, address, afterInit = true)
    }

    LaunchedEffect(Unit) {
        delay(ADDRESS_LOOKUP_WAIT_MS)
        waitingForAddresses = false
    }

    fun saveAddressRoles(updated: EarphoneAddresses) {
        if (updated != earphoneAddresses) {
            earphoneAddresses = updated
            prefs.edit().putStringSet(LE_AUDIO_ADDRESSES_PREF, java.util.HashSet(updated.encode())).apply()
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshKnownAddressRoles() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val bonded = runCatching { adapter.bondedDevices }.getOrDefault(emptySet())
        val historical = earphonePrefs.value.filter { isOppoEarphoneName(it.name, context) }.mapNotNull {
            runCatching { adapter.getRemoteDevice(it.address) }.getOrNull()
        }
        val known = (bonded + historical).distinctBy { it.address }
        val historicalAddresses = historical.mapTo(mutableSetOf()) { it.address }
        val audioOnly = known.filter {
            it.isLeAudioOnly(knownEarphone = it.address in historicalAddresses)
        }.map { it.address }
        saveAddressRoles(earphoneAddresses.update(EarphoneAddresses.decode(audioOnly)))
    }

    @SuppressLint("MissingPermission")
    fun rememberDiscoveredEarphone(device: BluetoothDevice, leAudio: Boolean) {
        if (device.isLeAudioOnly(knownEarphone = leAudio)) {
            saveAddressRoles(earphoneAddresses.update(EarphoneAddresses.decode(listOf(device.address))))
        } else if (!leAudio) {
            saveAddressRoles(earphoneAddresses.confirmControlAddress(device.address))
        }
        val address = earphoneAddresses.controlAddress(device.address) ?: return
        val name = runCatching { device.name }.getOrNull() ?: return
        if (isOppoEarphoneName(name, context) && earphonePrefs.value.none { earphoneAddresses.same(it.address, address) }) {
            earphonePrefs.value = PodImagePrefs.upsertConnected(prefs, xposedService, address, name)
        }
    }

    fun discoverEarphone(device: BluetoothDevice, leAudio: Boolean) {
        if (leAudio && !device.isLeAudioOnly(knownEarphone = true) &&
            !earphoneAddresses.isAudioOnly(device.address)
        ) {
            coroutineScope.launch {
                // Give a pending platform mapping a chance to arrive before saving ambiguous LE discovery.
                delay(ADDRESS_LOOKUP_WAIT_MS)
                if (bluetoothState.enabled) rememberDiscoveredEarphone(device, leAudio = true)
            }
        } else {
            rememberDiscoveredEarphone(device, leAudio)
        }
    }

    DisposableEffect(bluetoothState.enabled, bluetoothState.hasPermission) {
        var disposed = false
        if (bluetoothState.enabled && bluetoothState.hasPermission) {
            refreshKnownAddressRoles()
            earphoneProfiles.forEach { profile ->
                queryConnectedEarphones(context, profile) { devices ->
                    if (!disposed) devices.forEach { discoverEarphone(it, profile == BluetoothProfile.LE_AUDIO) }
                }
            }
        }
        onDispose { disposed = true }
    }

    LaunchedEffect(displayTitle, displayCapabilities) {
        Log.i(
            "OppoPods",
            "capability check: deviceName='$displayTitle', adaptive=${displayCapabilities.adaptiveSupported}, spatial=${displayCapabilities.spatialAudioSupported}, spatialSoundSwitch=${displayCapabilities.spatialSoundSwitchSupported}"
        )
    }

    LaunchedEffect(openEarphones, openAddress) {
        if (openEarphones) {
            while (backStack.size > 1) backStack.removeLast()
            awaitingStartupDetails = false
            selectedTab = MainTab.Earphones
            pendingCardAddress = openAddress
            if (openAddress != null) cardEntry++
            val matchesCard = openAddress == null || earphoneAddresses.same(connectedDeviceAddress, openAddress)
            if (matchesCard && hookConnected.value && connectedDeviceAddress.isNotBlank()) {
                detailDeviceAddress = connectedDeviceAddress
                earphonesPage = EarphonesPage.Controls
                pendingPopupDetails = false
            } else {
                earphonesPage = EarphonesPage.MyDevices
                pendingPopupDetails = true
            }
            refreshVisibleDevice(openAddress)
            onEarphonesOpened()
        }
    }

    LaunchedEffect(awaitingStartupDetails) {
        if (awaitingStartupDetails) {
            delay(STARTUP_CONNECTION_WAIT_MS)
            awaitingStartupDetails = false
        }
    }

    LaunchedEffect(pendingPopupDetails, pendingCardAddress) {
        if (pendingPopupDetails) {
            delay(5_000L)
            pendingPopupDetails = false
        }
    }

    LaunchedEffect(connection.requested) {
        val target = connection.requested ?: return@LaunchedEffect
        delay(18_000L)
        // Recover a missed ready broadcast without initiating a second connection.
        context.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_UI_INIT).apply {
            setPackage("com.android.bluetooth")
            putExtra(EXTRA_ADDRESS, target)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        delay(2_000L)
        if (connection.requested == target) connection = connection.error(earphoneAddresses, target)
    }

    LaunchedEffect(connection.recovering) {
        val target = connection.recovering ?: return@LaunchedEffect
        delay(20_000L)
        if (connection.recovering == target) connection = connection.copy(recovering = null)
    }

    fun resetVolatileDeviceState(targetMac: String? = detailDeviceAddress) {
        batterySnapshot = "" to BatteryParams()
        wearStatus.value = WearStatus()
        ancMode.value = NoiseControlMode.OFF
        smartAncLevel.value = null
        gameMode.value = false
        transparencyVocalEnhancement.value = false
        dualDeviceConnection.value = false
        hiRes.value = null
        eqPreset.value = -1
        eqDevicePresets.value = emptyList()
        tier1State.value = Tier1FeatureState()
        calibrationSnapshot = "" to null
        showFindDeviceDialog = false
        lastSpatialBroadcastAddress = ""
        spatialAudioMode.value = readSpatialAudioMode(prefs, earphoneAddresses, targetMac)
    }

    fun markDisconnected(address: String?) {
        connectedEarphones = if (address == null) ConnectedEarphones()
            else connectedEarphones.disconnected(earphoneAddresses, address)
        if (address == null ||
            connectedDeviceAddress.isBlank() ||
            earphoneAddresses.same(connectedDeviceAddress, address)
        ) {
            hookConnected.value = false
            connectedDeviceAddress = ""
            productId.value = null
            artworkColor = null
            sppYielded.value = false
            resetVolatileDeviceState(detailDeviceAddress)
        }
    }

    val broadcastReceiver = remember(lifecycle) {
        object : BroadcastReceiver() {
            override fun onReceive(p0: Context?, p1: Intent?) {
                val activeAddress = connectedDeviceAddress.takeIf { hookConnected.value && it.isNotBlank() }
                fun matchesActive(intent: Intent): Boolean =
                    earphoneAddresses.same(activeAddress, intent.getStringExtra(EXTRA_ADDRESS))

                when (p1?.action) {
                    OppoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        if (!matchesActive(p1)) return
                        val status = p1.getIntExtra("status", 1)
                        ancMode.value = when (status) {
                            1 -> NoiseControlMode.OFF
                            2 -> NoiseControlMode.NOISE_CANCELLATION
                            3 -> NoiseControlMode.TRANSPARENCY
                            4 -> NoiseControlMode.ADAPTIVE
                            5 -> NoiseControlMode.NOISE_CANCELLATION_SMART
                            6 -> NoiseControlMode.NOISE_CANCELLATION_LIGHT
                            7 -> NoiseControlMode.NOISE_CANCELLATION_MEDIUM
                            8 -> NoiseControlMode.NOISE_CANCELLATION_DEEP
                            else -> NoiseControlMode.OFF
                        }
                    }

                    OppoPodsAction.ACTION_PODS_SMART_ANC_LEVEL_CHANGED -> {
                        if (!matchesActive(p1)) return
                        val ord = p1.getIntExtra("ordinal", -1)
                        smartAncLevel.value = NoiseControlMode.entries.getOrNull(ord)
                    }

                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val address = p1.getStringExtra("address") ?: return
                        if (!matchesActive(p1)) return
                        val battery = p1.getParcelableExtra("status", BatteryParams::class.java) ?: return
                        batterySnapshot = address to battery
                    }

                    OppoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED -> {
                        if (!matchesActive(p1)) return
                        wearStatus.value = WearStatus(
                            left = wearStateFromExtra(p1.getIntExtra("left_wear_status", -1)),
                            right = wearStateFromExtra(p1.getIntExtra("right_wear_status", -1)),
                            case = wearStateFromExtra(p1.getIntExtra("case_wear_status", -1))
                        )
                    }

                    OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED -> {
                        if (!matchesActive(p1)) return
                        gameMode.value = p1.getBooleanExtra("enabled", false)
                    }

                    OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        if (!matchesActive(p1)) return
                        transparencyVocalEnhancement.value = p1.getBooleanExtra("enabled", false)
                    }

                    OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED -> {
                        if (!matchesActive(p1)) return
                        lastSpatialBroadcastAddress = p1.getStringExtra(EXTRA_ADDRESS) ?: return
                        spatialAudioMode.value = writeSpatialAudioMode(
                            prefs, earphoneAddresses, lastSpatialBroadcastAddress,
                            p1.getIntExtra("mode", ConfigManager.SPATIAL_AUDIO_OFF)
                        )
                    }

                    OppoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED -> {
                        if (!matchesActive(p1)) return
                        eqPreset.value = p1.getIntExtra("preset", -1)
                        eqDevicePresets.value = runCatching {
                            Json.decodeFromString(
                                ListSerializer(EqDevicePreset.serializer()),
                                p1.getStringExtra(OppoPodsAction.EXTRA_EQ_ENTRIES_JSON).orEmpty(),
                            )
                        }.getOrDefault(emptyList())
                    }

                    OppoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED -> {
                        if (!matchesActive(p1)) return
                        dualDeviceConnection.value = p1.getBooleanExtra("enabled", false)
                    }

                    OppoPodsAction.ACTION_PODS_HI_RES_CHANGED -> {
                        val address = p1.getStringExtra(EXTRA_ADDRESS) ?: return
                        val enabled = p1.getBooleanExtra("enabled", false)
                        connectedEarphones = connectedEarphones.updateHiRes(earphoneAddresses, address, enabled)
                        if (matchesActive(p1)) hiRes.value = enabled
                    }

                    OppoPodsAction.ACTION_PODS_SPP_YIELD_CHANGED -> {
                        if (!matchesActive(p1)) return
                        sppYielded.value = p1.getBooleanExtra(OppoPodsAction.EXTRA_YIELDED, false)
                    }
                    OppoPodsAction.ACTION_PODS_CONTROL_FAILURE -> {
                        if (!matchesActive(p1)) return
                        val rejected = p1.getBooleanExtra(OppoPodsAction.EXTRA_CONTROL_REJECTED, false)
                        Toast.makeText(
                            context,
                            p1.spatialHiResMessage() ?: when {
                                p1.getBooleanExtra(OppoPodsAction.EXTRA_CHECK_WEAR, false) -> R.string.anc_check_wear
                                rejected -> R.string.control_rejected
                                else -> R.string.control_unconfirmed
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    OppoPodsAction.ACTION_PODS_ALIAS_RESULT -> {
                        if (!matchesActive(p1)) return
                        val success = p1.getBooleanExtra(OppoPodsAction.EXTRA_ALIAS_SUCCESS, false)
                        Toast.makeText(
                            context,
                            if (success) R.string.alias_success else R.string.alias_failed,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED -> {
                        if (!matchesActive(p1)) return
                        val json = p1.getStringExtra(OppoPodsAction.EXTRA_TIER1_STATE_JSON)
                        val decoded = json?.let {
                            runCatching {
                                Json.decodeFromString(Tier1FeatureState.serializer(), it)
                            }.getOrNull()
                        }
                        if (decoded != null) {
                            tier1State.value = decoded
                        }
                    }

                    OppoPodsAction.ACTION_PODS_CALIBRATION_STATE -> {
                        if (!matchesActive(p1)) return
                        val address = p1.getStringExtra("address") ?: return
                        val json = p1.getStringExtra(OppoPodsAction.EXTRA_CALIBRATION_JSON)
                        val state = json?.let {
                            runCatching { Json.decodeFromString(CalibrationState.serializer(), it) }.getOrNull()
                        }
                        calibrationSnapshot = address to state
                    }
                    OppoPodsAction.ACTION_PODS_ARTWORK_COLOR -> {
                        val address = p1.getStringExtra("address")
                        if (connectedDeviceAddress.isNotBlank() &&
                            earphoneAddresses.same(connectedDeviceAddress, address)
                        ) {
                            artworkColor = p1.getIntExtra("artwork_color", -1).takeIf { it >= 0 }
                        }
                    }
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        val address = p1.getStringExtra("address")?.takeIf { it.isNotBlank() } ?: return
                        if (earphoneAddresses.isAudioOnly(address)) return
                        val deviceName = p1.getStringExtra("device_name").orEmpty()
                        val requested = earphoneAddresses.same(address, connection.requested)
                        connection = connection.settled(earphoneAddresses, address)
                        connectedEarphones = connectedEarphones.connected(earphoneAddresses, address)
                        val known = earphonePrefs.value.firstOrNull { earphoneAddresses.same(it.address, address) }
                        if (known == null || (deviceName.isNotBlank() && known.name != deviceName)) {
                            earphonePrefs.value = PodImagePrefs.upsertConnected(prefs, xposedService, address, deviceName)
                        }
                        val selection = when {
                            pendingPopupDetails && pendingCardAddress != null -> pendingCardAddress
                            earphonesPage == EarphonesPage.Controls -> detailDeviceAddress
                            else -> null
                        }
                        if (!requested && !acceptsEarphoneDetails(earphoneAddresses, address, selection, connectedDeviceAddress)) {
                            return
                        }
                        if (!earphoneAddresses.same(connectedDeviceAddress, address)) {
                            productId.value = null
                            artworkColor = null
                            if (connectedDeviceAddress.isNotBlank()) {
                                // 直接切换到新设备时清空旧设备的全部运行时易失态
                                resetVolatileDeviceState(address)
                            } else if (!earphoneAddresses.same(lastSpatialBroadcastAddress, address)) {
                                spatialAudioMode.value = readSpatialAudioMode(prefs, earphoneAddresses, address)
                            }
                        }
                        connectedDeviceAddress = address
                        productId.value = p1.getStringExtra("product_id") ?: productId.value
                        p1.getIntExtra("artwork_color", -1).takeIf { it >= 0 }?.let { artworkColor = it }
                        hookConnected.value = true
                        val openAtStartup = awaitingStartupDetails && backStack.lastOrNull() == Screen.Main
                        awaitingStartupDetails = false
                        val matchesCard = pendingCardAddress == null || earphoneAddresses.same(address, pendingCardAddress)
                        if ((pendingPopupDetails && matchesCard) || openAtStartup) {
                            pendingPopupDetails = false
                            detailDeviceAddress = address
                            earphonesPage = EarphonesPage.Controls
                            selectedTab = MainTab.Earphones
                        }
                        if (requested && selectedTab == MainTab.Earphones) {
                            if (earphonesPage == EarphonesPage.AddDevice) earphonesPage = EarphonesPage.MyDevices
                            if (earphonesPage == EarphonesPage.Controls) detailDeviceAddress = address
                        }
                    }

                    OppoPodsAction.ACTION_PODS_CONNECTION_STATE_CHANGED -> {
                        val address = p1.getStringExtra(EXTRA_ADDRESS)?.takeIf { it.isNotBlank() } ?: return
                        when (p1.getStringExtra("state")) {
                            // A pending handshake is not a disconnect, especially for another MAC.
                            "connecting" -> if (!earphoneAddresses.same(connectedDeviceAddress, address)) {
                                connection = connection.progress(earphoneAddresses, address)
                            }
                            "disconnected" -> {
                                if (earphoneAddresses.same(connection.recovering, address)) {
                                    connection = connection.copy(recovering = null)
                                }
                                markDisconnected(address)
                            }
                            "error" -> {
                                markDisconnected(address)
                                connection = connection.error(earphoneAddresses, address)
                            }
                        }
                    }

                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        val address = p1.getStringExtra(EXTRA_ADDRESS)?.takeIf { it.isNotBlank() } ?: return
                        if (p1.getStringExtra("reason") == "rfcomm_cover_closed") {
                            connection = connection.settled(earphoneAddresses, address)
                        }
                        markDisconnected(address)
                    }

                    OppoPodsAction.ACTION_MODULE_BLUETOOTH_SERVICE_ALIVE -> {
                        lastBluetoothServiceAliveMs = SystemClock.elapsedRealtime()
                        bluetoothServiceResponsive = true
                        if (sentFromPackage == "com.android.bluetooth") {
                            p1.getStringArrayListExtra(OppoPodsAction.EXTRA_LE_AUDIO_ADDRESSES)?.let { entries ->
                                saveAddressRoles(earphoneAddresses.update(EarphoneAddresses.decode(entries)))
                                waitingForAddresses = false
                            }
                            // Only a complete Bluetooth reply can retire a stale detail after pause.
                            p1.getStringArrayListExtra(OppoPodsAction.EXTRA_TRACKED_PODS)?.let { tracked ->
                                connectedEarphones.missingFrom(earphoneAddresses, tracked).forEach(::markDisconnected)
                            }
                        }
                    }

                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED -> {
                        val device = p1.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            ?: return
                        when (p1.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                val leAudio = p1.action == BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED
                                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                    (leAudio || p1.action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                                ) {
                                    sendBluetoothModuleBroadcast(
                                        context, OppoPodsAction.ACTION_PODS_UI_INIT, earphoneAddresses.controlAddress(device.address),
                                    )
                                }
                                // RFCOMM/ACL events own readiness. A2DP may briefly disconnect during codec or route changes.
                                discoverEarphone(device, leAudio)
                            }
                        }
                    }

                    BluetoothDevice.ACTION_UUID,
                    BluetoothAdapter.ACTION_STATE_CHANGED,
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        bluetoothState = readBluetoothState(context)
                        if (bluetoothState.enabled) {
                            if (bluetoothState.hasPermission) refreshKnownAddressRoles()
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                sendBluetoothModuleBroadcast(context, OppoPodsAction.ACTION_PODS_UI_INIT)
                            }
                        } else {
                            connection = ConnectionFeedback()
                            markDisconnected(null)
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(context, broadcastReceiver) {
        val serviceListener: (io.github.libxposed.service.XposedService?) -> Unit = { service ->
            xposedService = service
        }
        OppoPodsApp.addServiceListener(serviceListener)

        context.registerReceiver(broadcastReceiver, IntentFilter().apply {
            addAction(OppoPodsAction.ACTION_PODS_ANC_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_SMART_ANC_LEVEL_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_BATTERY_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_HI_RES_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_SPP_YIELD_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_CONTROL_FAILURE)
            addAction(OppoPodsAction.ACTION_PODS_ALIAS_RESULT)
            addAction(OppoPodsAction.ACTION_PODS_CONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_ARTWORK_COLOR)
            addAction(OppoPodsAction.ACTION_PODS_CALIBRATION_STATE)
            addAction(OppoPodsAction.ACTION_PODS_CONNECTION_STATE_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
            addAction(OppoPodsAction.ACTION_MODULE_BLUETOOTH_SERVICE_ALIVE)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_UUID)
        }, Context.RECEIVER_EXPORTED)

        onDispose {
            try {
                context.unregisterReceiver(broadcastReceiver)
            } catch (_: Exception) {}
            OppoPodsApp.removeServiceListener(serviceListener)
        }
    }

    LifecycleResumeEffect(context) {
        bluetoothState = readBluetoothState(context)
        onPauseOrDispose {
            foregroundQueries.pause()
            sendBluetoothModuleBroadcast(context, OppoPodsAction.ACTION_PODS_UI_CLOSED)
        }
    }

    // Register the receiver first. Do not restart the timer on replies, which
    // can change hookConnected and the selected device during a snapshot.
    ForegroundEffect(context, selectedTab) {
        while (true) {
            val address = if (pendingPopupDetails) pendingCardAddress
                else detailDeviceAddress.takeIf { earphonesPage == EarphonesPage.Controls }
            refreshVisibleDevice(address)
            delay(30_000L)
        }
    }

    ForegroundEffect(lastBluetoothServiceAliveMs) {
        val last = lastBluetoothServiceAliveMs
        if (last > 0L) {
            delay((last + 75_000L - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        }
        if (lastBluetoothServiceAliveMs == last) bluetoothServiceResponsive = false
    }

    fun targetControlAddress(): String? =
        connectedDeviceAddress.takeIf { detailConnected && it.isNotBlank() }
            ?: detailDeviceAddress?.takeIf { it.isNotBlank() }?.let { earphoneAddresses.controlAddress(it) ?: it }
            ?: connectedDeviceAddress.takeIf { it.isNotBlank() }

    fun Intent.putTargetAddressExtra() {
        targetControlAddress()?.let { putExtra(EXTRA_ADDRESS, it) }
    }

    fun setAncMode(mode: NoiseControlMode) {
        ancMode.value = mode
        val status = when (mode) {
            NoiseControlMode.OFF -> 1
            NoiseControlMode.NOISE_CANCELLATION -> 2
            NoiseControlMode.TRANSPARENCY -> 3
            NoiseControlMode.ADAPTIVE -> 4
            NoiseControlMode.NOISE_CANCELLATION_SMART -> 5
            NoiseControlMode.NOISE_CANCELLATION_LIGHT -> 6
            NoiseControlMode.NOISE_CANCELLATION_MEDIUM -> 7
            NoiseControlMode.NOISE_CANCELLATION_DEEP -> 8
        }
        Intent(OppoPodsAction.ACTION_ANC_SELECT).apply {
            putTargetAddressExtra()
            this.putExtra("status", status)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun setGameMode(enabled: Boolean) {
        Intent(OppoPodsAction.ACTION_GAME_MODE_SET).apply {
            putTargetAddressExtra()
            this.putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun setTransparencyVocalEnhancement(enabled: Boolean) {
        transparencyVocalEnhancement.value = enabled
        Intent(OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET).apply {
            putTargetAddressExtra()
            this.putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun clearPodConnectionState() {
        connection = ConnectionFeedback()
        markDisconnected(null)
    }

    fun onDeviceSelected(device: BluetoothDevice) {
        if (connection.requested != null) return
        if (device.isLeAudioOnly()) {
            saveAddressRoles(earphoneAddresses.update(EarphoneAddresses.decode(listOf(device.address))))
        }
        val address = earphoneAddresses.controlAddress(device.address)
        if (address == null) {
            connection = ConnectionFeedback(failed = device.address)
            return
        }
        val controlDevice = if (address == device.address) device else {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address) ?: return
        }
        connection = ConnectionFeedback(requested = address)
        selectedTab = MainTab.Earphones
        Intent(OppoPodsAction.ACTION_CONNECT_POD_REQUEST).apply {
            putExtra("device", controlDevice)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun sendSpatialAudioMode(address: String, mode: Int, confirmed: Boolean = false) {
        context.sendPodControl(Intent(OppoPodsAction.ACTION_SPATIAL_AUDIO_SET).apply {
            putExtra(EXTRA_ADDRESS, address)
            putExtra("mode", mode)
            if (confirmed) putExtra(OppoPodsAction.EXTRA_CONFIRM_HI_RES_SWITCH, true)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    fun setSpatialAudioMode(mode: Int) {
        val address = targetControlAddress() ?: return
        val normalizedMode = mode.coerceIn(ConfigManager.SPATIAL_AUDIO_OFF, ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING)
        if (normalizedMode != ConfigManager.SPATIAL_AUDIO_OFF && displayCapabilities.spatialHiResMutex && hiRes.value == true) {
            spatialSwitchConfirmation = SpatialSwitchConfirmation(address, normalizedMode)
        } else {
            sendSpatialAudioMode(address, normalizedMode)
        }
    }

    fun setEqPreset(preset: Int) {
        Intent(OppoPodsAction.ACTION_EQ_PRESET_SET).apply {
            putTargetAddressExtra()
            this.putExtra("preset", preset)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun saveEqPreset(original: EqDevicePreset, updated: EqDevicePreset) {
        Intent(OppoPodsAction.ACTION_EQ_PRESET_SAVE).apply {
            putTargetAddressExtra()
            putExtra("id", updated.id)
            putExtra("name", updated.name)
            putIntegerArrayListExtra("frequencies", ArrayList(updated.frequencies))
            putIntegerArrayListExtra("gains", ArrayList(updated.gains))
            putExtra("min_value", updated.minValue)
            putExtra("max_value", updated.maxValue)
            if (updated.id != 0) {
                putExtra(OppoPodsAction.EXTRA_EQ_ENTRIES_JSON, Json.encodeToString(EqDevicePreset.serializer(), original))
            }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun deleteEqPreset(entry: EqDevicePreset) {
        Intent(OppoPodsAction.ACTION_EQ_PRESET_DELETE).apply {
            putTargetAddressExtra()
            putExtra(
                OppoPodsAction.EXTRA_EQ_ENTRIES_JSON,
                Json.encodeToString(ListSerializer(EqDevicePreset.serializer()), listOf(entry)),
            )
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun setDualDeviceConnection(enabled: Boolean) {
        Intent(OppoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET).apply {
            putTargetAddressExtra()
            this.putExtra("enabled", enabled)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun sendTier1Action(action: String, address: String, configure: Intent.() -> Unit = {}) {
        if (!hookConnected.value || !earphoneAddresses.same(connectedDeviceAddress, address)) return
        Intent(action).apply {
            putExtra(EXTRA_ADDRESS, address)
            configure()
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun queryDualDevices(headsetAddress: String) {
        sendTier1Action(OppoPodsAction.ACTION_TIER1_SOURCE_DEVICES_QUERY, headsetAddress)
    }

    fun operateMultiConnect(headsetAddress: String, operation: Int, sourceAddress: String) {
        sendTier1Action(OppoPodsAction.ACTION_TIER1_MULTI_CONNECT, headsetAddress) {
            putExtra(OppoPodsAction.EXTRA_MULTI_CONNECT_OPERATION, operation)
            putExtra(OppoPodsAction.EXTRA_DEVICE_ADDRESS, sourceAddress)
        }
    }

    fun setPreferredDevice(headsetAddress: String, sourceAddress: String?) {
        sendTier1Action(OppoPodsAction.ACTION_TIER1_PREFERRED_DEVICE_SET, headsetAddress) {
            sourceAddress?.let { putExtra(OppoPodsAction.EXTRA_DEVICE_ADDRESS, it) }
        }
    }

    fun setAutoSwitchLink(headsetAddress: String, enabled: Boolean) {
        sendTier1Action(OppoPodsAction.ACTION_TIER1_AUTO_SWITCH_SET, headsetAddress) {
            putExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, enabled)
        }
    }

    fun setHiRes(address: String, enabled: Boolean) {
        if (!detailConnected || !earphoneAddresses.same(connectedDeviceAddress, address)) return
        Intent(OppoPodsAction.ACTION_HI_RES_SET).apply {
            putExtra(EXTRA_ADDRESS, address)
            this.putExtra("enabled", enabled)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun sendBluetoothTier1(action: String, configure: Intent.() -> Unit) {
        Intent(action).apply {
            putTargetAddressExtra()
            configure()
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendPodControl(this)
        }
    }

    fun setKeyFunctions(entries: List<KeyFunctionEntry>) {
        if (entries.isEmpty()) return
        val merged = tier1State.value.keyFunctions.toMutableList()
        entries.forEach { entry ->
            val idx = merged.indexOfFirst {
                it.deviceType == entry.deviceType &&
                    it.deviceButton == entry.deviceButton &&
                    it.buttonAction == entry.buttonAction
            }
            if (idx >= 0) merged[idx] = entry else merged.add(entry)
        }
        tier1State.value = tier1State.value.copy(keyFunctions = merged)
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_KEY_FUNCTIONS_SET) {
            putExtra(
                OppoPodsAction.EXTRA_KEY_FUNCTIONS_JSON,
                Json.encodeToString(ListSerializer(KeyFunctionEntry.serializer()), entries),
            )
        }
    }

    fun setAncCycle(type: Int, mask: Int) {
        if (displayCapabilities.tier1.linkAudio == null) {
            tier1State.value = tier1State.value.copy(
                ancCycleMasks = tier1State.value.ancCycleMasks + (type to mask),
            )
        }
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_ANC_CYCLE_SET) {
            putExtra(OppoPodsAction.EXTRA_ANC_CYCLE_TYPE, type)
            putExtra(OppoPodsAction.EXTRA_ANC_CYCLE_MASK, mask)
        }
    }

    fun setFindDevice(ringing: Boolean) {
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_FIND_DEVICE_SET) {
            putExtra(OppoPodsAction.EXTRA_FIND_DEVICE_RINGING, ringing)
        }
    }

    fun sendPersonalNoiseAction(action: Int) {
        when (action) {
            PersonalNoiseConst.ACTION_START -> {
                tier1State.value = tier1State.value.copy(
                    personalNoiseMeasuring = true,
                    personalNoiseErrorCode = null,
                    personalNoiseResultCode = null,
                )
            }
            PersonalNoiseConst.ACTION_CANCEL -> {
                tier1State.value = tier1State.value.copy(personalNoiseMeasuring = false)
            }
        }
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_PERSONAL_NOISE_ACTION) {
            putExtra(OppoPodsAction.EXTRA_PERSONAL_NOISE_ACTION, action)
        }
    }

    fun setFeatureSwitch(featureId: Int, enabled: Boolean) {
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_FEATURE_SWITCH_SET) {
            putExtra(OppoPodsAction.EXTRA_FEATURE_ID, featureId)
            putExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, enabled)
        }
    }

    fun setSmartCall(enabled: Boolean) {
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_SMART_CALL_SET) {
            putExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, enabled)
        }
    }

    fun setBassEngine(minValue: Int, maxValue: Int, value: Int) {
        tier1State.value = tier1State.value.copy(
            bassEngine = tier1State.value.bassEngine.copy(
                minValue = minValue,
                maxValue = maxValue,
                currentValue = value,
                known = true,
            ),
        )
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_BASS_ENGINE_SET) {
            putExtra(OppoPodsAction.EXTRA_BASS_MIN, minValue)
            putExtra(OppoPodsAction.EXTRA_BASS_MAX, maxValue)
            putExtra(OppoPodsAction.EXTRA_BASS_VALUE, value)
        }
    }

    fun setPromptVolume(volume: Int) {
        tier1State.value = tier1State.value.copy(promptVolume = volume)
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_PROMPT_VOLUME_SET) {
            putExtra(OppoPodsAction.EXTRA_PROMPT_VOLUME, volume)
        }
    }

    fun setTapLevel(level: Int) {
        tier1State.value = tier1State.value.copy(
            tapLevel = tier1State.value.tapLevel.copy(value = level, known = true),
        )
        sendBluetoothTier1(OppoPodsAction.ACTION_TIER1_TAP_LEVEL_SET) {
            putExtra(OppoPodsAction.EXTRA_TAP_LEVEL, level)
        }
    }

    fun requestDeviceConnection(address: String, connect: Boolean) {
        val target = if (connect) {
            earphoneAddresses.controlAddress(address) ?: return
        } else {
            earphoneAddresses.controlAddress(address)
                ?.takeIf { it in connectedEarphones.addresses(earphoneAddresses) } ?: return
        }
        val device = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(target)
        }.getOrNull() ?: return
        if (connect) {
            onDeviceSelected(device)
        } else {
            connection = connection.settled(earphoneAddresses, target)
            markDisconnected(target)
            Intent(OppoPodsAction.ACTION_DISCONNECT_POD_REQUEST).apply {
                putExtra("device", device)
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                context.sendBroadcast(this)
            }
        }
    }

    fun onConnectedDeviceClick(address: String) {
        val target = earphoneAddresses.controlAddress(address)
            ?.takeIf { it in connectedEarphones.addresses(earphoneAddresses) } ?: return
        awaitingStartupDetails = false
        pendingPopupDetails = false
        detailDeviceAddress = target
        earphonesPage = EarphonesPage.Controls
        if (!earphoneAddresses.same(connectedDeviceAddress, target)) {
            connectedDeviceAddress = ""
            hookConnected.value = false
            productId.value = null
            artworkColor = null
            sppYielded.value = false
            cardEntry++
            resetVolatileDeviceState(target)
        }
        refreshVisibleDevice(target)
    }

    fun backToMyDevices() {
        awaitingStartupDetails = false
        pendingPopupDetails = false
        earphonesPage = EarphonesPage.MyDevices
    }

    fun openBluetoothSettings() {
        val action = if (bluetoothState.enabled) Settings.ACTION_BLUETOOTH_SETTINGS else BluetoothAdapter.ACTION_REQUEST_ENABLE
        Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(this) }
                .onFailure { Toast.makeText(context, R.string.connect_failed, Toast.LENGTH_SHORT).show() }
        }
    }

    fun openDevicePicker() {
        awaitingStartupDetails = false
        pendingPopupDetails = false
        earphonesPage = EarphonesPage.AddDevice
        selectedTab = MainTab.Earphones
        if (bluetoothState.enabled) {
            sendBluetoothModuleBroadcast(context, OppoPodsAction.ACTION_PODS_UI_INIT)
        }
    }

    @SuppressLint("MissingPermission")
    fun openSystemHeadsetSettings() {
        val address = connectedDeviceAddress
        if (earphonesPage != EarphonesPage.Controls || !detailConnected || address.isBlank()) {
            Toast.makeText(context, R.string.connect_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val device = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
        }.getOrNull()
        if (device == null) {
            Toast.makeText(context, R.string.connect_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Intent().apply {
            setClassName("com.android.settings", "com.android.settings.bluetooth.MiuiHeadsetActivity")
            putExtra("android.bluetooth.device.extra.DEVICE", device)
            putExtra("bluetoothaddress", device.address)
            putExtra("MIUI_HEADSET_SUPPORT", ConfigManager.fakeSupport())
            putExtra("COME_FROM", "MIUI_BLUETOOTH_SETTINGS")
            putExtra("DEVICE_ID", ConfigManager.fakeDeviceId())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(this) }
                .onFailure { Toast.makeText(context, R.string.connect_failed, Toast.LENGTH_SHORT).show() }
        }
    }

    fun setSppYield(yielded: Boolean, reason: String = "ui") {
        sppYielded.value = yielded
        Intent(OppoPodsAction.ACTION_HEYTAP_SPP_YIELD_SET).apply {
            putTargetAddressExtra()
            putExtra(OppoPodsAction.EXTRA_YIELDED, yielded)
            putExtra("reason", reason)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun openRealmeLink() {
        if (!detailConnected || !displayCapabilities.realmeLinkSupported ||
            !earphoneAddresses.same(connectedDeviceAddress, detailDeviceAddress)) return
        val domestic = context.packageManager.getLaunchIntentForPackage("com.realme.linkcn")
        val launch = domestic ?: context.packageManager.getLaunchIntentForPackage("com.realme.link")
        if (launch == null) {
            Toast.makeText(context, R.string.realme_link_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val wasYielded = sppYielded.value
        if (!wasYielded) setSppYield(true, reason = "open_realme_link")
        runCatching {
            context.startActivity(launch.apply {
                // Only the domestic Link integration documents a device address extra.
                if (domestic != null) putExtra("pods_device_mac_key", connectedDeviceAddress)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure {
            if (!wasYielded) setSppYield(false, reason = "realme_link_failed")
            Toast.makeText(context, R.string.realme_link_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun openHeyMelodyWithYield() {
        val launchIntent = context.packageManager.getLaunchIntentForPackage("com.heytap.headset")
        if (launchIntent == null) {
            Toast.makeText(context, R.string.heytap_not_installed, Toast.LENGTH_SHORT).show()
            return
        }
        setSppYield(true, reason = "open_heytap")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launchIntent) }
            .onFailure { Toast.makeText(context, R.string.heytap_not_installed, Toast.LENGTH_SHORT).show() }
    }

    fun refreshStatus() {
        if (hookConnected.value) {
            context.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
                putTargetAddressExtra()
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    fun restartScopes(packages: List<String>) {
        if (packages.isEmpty() || restartingScopes) return
        restartingScopes = true
        coroutineScope.launch {
            val success = withContext(Dispatchers.IO) {
                RootManager.restartPackages(packages)
            }
            restartingScopes = false
            showRestartScopeDialog = false
            if (success && "com.android.bluetooth" in packages) {
                clearPodConnectionState()
            }
            Toast.makeText(
                context,
                if (success) R.string.restart_scope_success else R.string.restart_scope_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val topScreen = backStack.lastOrNull()
    val protocolAddress = detailDeviceAddress?.let(earphoneAddresses::controlAddress)
        ?.let(A2dpPreferences::addressKey)?.takeIf {
            selectedTab == MainTab.Earphones && earphonesPage == EarphonesPage.Controls &&
                (topScreen == Screen.Main || (topScreen as? Screen.Protocol)?.address == it)
        }
    val control = protocolAddress?.let { address ->
        rememberProtocolControl(
            address = address,
            connected = detailConnected && !sppYielded.value,
            hiRes = if (displayCapabilities.hiResSupported) hiRes.value else false,
            hiResSupported = displayCapabilities.hiResSupported,
            spatialBlocked = displayCapabilities.spatialHiResMutex &&
                spatialAudioMode.value != ConfigManager.SPATIAL_AUDIO_OFF,
            dual = displayDualDeviceConnection,
            autoAdded = address in leAudioConfig.value.quickAdded,
            service = xposedService,
            updateLe = { add ->
                val updated = leAudioConfig.value.withQuickDevice(address, add).normalized()
                leAudioConfig.value = ConfigManager.updateLeAudio(context, prefs, xposedService, updated)
                broadcastConfigChanged(context, "com.android.bluetooth")
            },
            disableDual = {
                sendTier1Action(OppoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET, address) {
                    putExtra("enabled", false)
                }
            },
            setHiRes = { setHiRes(address, it) },
        )
    }

    val navContent: NavEntryBuilder.() -> Unit = {
        entry<Screen.Main> {
            BackHandler(
                enabled = backStack.lastOrNull() == Screen.Main &&
                    selectedTab == MainTab.Earphones && earphonesPage != EarphonesPage.MyDevices,
                onBack = ::backToMyDevices,
            )
            MainTabsScaffold(
                protocol = if (protocolAddress != null && control != null) {
                    AudioProtocolLink(control.summary, control.blocksDual) {
                        backStack.openScreen(Screen.Main, Screen.Protocol(protocolAddress))
                    }
                } else null,
                tabs = tabs,
                selectedTab = selectedTab,
                onTabSelected = {
                    selectedTab = it
                    awaitingStartupDetails = false
                    if (it != MainTab.Earphones && earphonesPage != EarphonesPage.Controls) {
                        backToMyDevices()
                    }
                },
                xposedService = xposedService,
                bluetoothServiceResponsive = bluetoothServiceResponsive,
                bluetoothEnabled = bluetoothState.enabled,
                hasBluetoothPermission = bluetoothState.hasPermission,
                onRequestBluetoothPermission = { bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                bondedDeviceCount = bluetoothState.bondedCount,
                onBluetoothStatusClick = { openBluetoothSettings() },
                onPairedBluetoothClick = {
                    backToMyDevices()
                    selectedTab = MainTab.Earphones
                },
                earphonesPage = earphonesPage,
                cardEntry = cardEntry,
                detailConnected = detailConnected,
                detailDevice = detailDevice,
                displayTitle = displayTitle,
                displayBattery = displayBattery,
                displayWearStatus = displayWearStatus,
                ancSupported = displayCapabilities.ancSupported,
                displayAnc = displayAnc,
                onAncModeChange = { setAncMode(it) },
                smartAncLevel = displaySmartAncLevel,
                displayTransparencyVocalEnhancement = displayTransparencyVocalEnhancement,
                onTransparencyVocalEnhancementChange = { setTransparencyVocalEnhancement(it) },
                displayGameMode = displayGameMode,
                gameModeSupported = displayCapabilities.gameModeSupported,
                onGameModeChange = { setGameMode(it) },
                spatialAudioMode = spatialAudioMode.value,
                onSpatialAudioModeChange = { setSpatialAudioMode(it) },
                equalizerVisible = displayCapabilities.eqPresets.isNotEmpty() ||
                    displayCapabilities.customEqSupported,
                dualDeviceSupported = displayCapabilities.dualDeviceSupported,
                deviceListSupported = displayCapabilities.tier1.multiDeviceListSupported,
                earControlSupported = displayCapabilities.control.actions.isNotEmpty() ||
                    displayCapabilities.control.tapLevelSettingSupported || displayCapabilities.control.longPressVolumeSupported,
                personalNoiseSupported = displayCapabilities.tier1.personalNoiseSupported,
                findDeviceSupported = displayCapabilities.tier1.findDeviceSupported,
                findDeviceRinging = tier1State.value.findDeviceRinging,
                bassEngineSupported = displayCapabilities.tier1.bassEngineSupported &&
                    displayCapabilities.tier1.linkAudio == null,
                linkSound = { enabled ->
                    val profile = displayCapabilities.tier1.linkAudio
                    if (profile != null && detailConnected) {
                        LinkAudioPreferences(profile, tier1State.value.linkAudio, enabled,
                            setSound = { band, value ->
                                sendBluetoothTier1(OppoPodsAction.ACTION_LINK_SOUND_SET) {
                                    putExtra(OppoPodsAction.EXTRA_LINK_BAND, band)
                                    putExtra(OppoPodsAction.EXTRA_BASS_VALUE, value)
                                }
                            },
                            setSwitch = ::setFeatureSwitch,
                        )
                    }
                },
                bassEngineState = tier1State.value.bassEngine,
                sppYielded = sppYielded.value,
                onSppYieldChange = { setSppYield(it) },
                onOpenHeyMelody = { openHeyMelodyWithYield() },
                onOpenRealmeLink = if (displayCapabilities.realmeLinkSupported) ::openRealmeLink else null,
                onOpenEqualizer = { backStack.openScreen(Screen.Main, Screen.Equalizer) },
                onOpenMoreFeatures = {
                    if (connectedDeviceAddress.isNotBlank()) {
                        backStack.openScreen(Screen.Main, Screen.MoreEarphoneFeatures(connectedDeviceAddress))
                    }
                },
                onOpenDualDevices = {
                    if (connectedDeviceAddress.isNotBlank()) {
                        backStack.openScreen(Screen.Main, Screen.DualDevices(connectedDeviceAddress))
                    }
                },
                onOpenEarControl = {
                    if (connectedDeviceAddress.isNotBlank()) {
                        backStack.openScreen(Screen.Main, Screen.EarControl(connectedDeviceAddress))
                    }
                },
                onOpenPersonalNoise = {
                    if (connectedDeviceAddress.isNotBlank()) {
                        backStack.openScreen(Screen.Main, Screen.PersonalNoise(connectedDeviceAddress))
                    }
                },
                onFindDeviceClick = { showFindDeviceDialog = true },
                onBassEngineChange = { minValue, maxValue, value ->
                    setBassEngine(minValue, maxValue, value)
                },
                displayDualDeviceConnection = displayDualDeviceConnection,
                onDualDeviceConnectionChange = { setDualDeviceConnection(it) },
                spatialAudioSupported = displayCapabilities.spatialAudioSupported,
                spatialSoundSupported = displayCapabilities.spatialSoundSwitchSupported,
                noiseOptions = displayCapabilities.control.noise,
                earphonePrefs = visibleEarphones,
                earphoneAddresses = earphoneAddresses,
                waitingForAddresses = waitingForAddresses && bluetoothState.enabled,
                artworkProductId = productId.value?.takeUnless { it == "000000" },
                artworkColor = artworkColor,
                artworkActive = selectedTab == MainTab.Earphones && backStack.lastOrNull() == Screen.Main,
                connectedDeviceAddresses = connectedEarphones.addresses(earphoneAddresses),
                hiResDeviceAddresses = connectedEarphones.hiResAddresses(earphoneAddresses),
                connectingDeviceAddress = (connection.requested ?: connection.recovering)?.let(earphoneAddresses::canonical),
                showConnectErrorDialog = connection.failed != null,
                onDeviceSelected = { onDeviceSelected(it) },
                onConnectedDeviceClick = { onConnectedDeviceClick(it) },
                onDeviceDisconnect = { requestDeviceConnection(it, connect = false) },
                onDeviceConnect = { requestDeviceConnection(it, connect = true) },
                onDismissConnectError = { connection = connection.copy(failed = null) },
                appLanguage = appLanguage,
                onAppLanguageChange = {
                    appLanguage.value = it
                    onAppLanguageChange(it)
                },
                onOpenDiagnostics = { backStack.openScreen(Screen.Main, Screen.Diagnostics) },
                onOpenConnectionPopup = { backStack.openScreen(Screen.Main, Screen.ConnectionPopupSettings()) },
                onOpenSuperIsland = { backStack.openScreen(Screen.Main, Screen.SuperIslandSettings) },
                onOpenDeviceInterconnection = { backStack.openScreen(Screen.Main, Screen.DeviceInterconnectionSettings) },
                onOpenBehavior = { backStack.openScreen(Screen.Main, Screen.BehaviorSettings) },
                onOpenMiscellaneous = { backStack.openScreen(Screen.Main, Screen.MiscellaneousSettings) },
                onOpenTheme = { backStack.openScreen(Screen.Main, Screen.Theme) },
                onOpenLeAudio = { backStack.openScreen(Screen.Main, Screen.LeAudio) },
                onOpenAbout = { backStack.openScreen(Screen.Main, Screen.About) },
                onBackToMyDevices = { backToMyDevices() },
                onOpenDevicePicker = { openDevicePicker() },
                onOpenSystemHeadsetSettings = { openSystemHeadsetSettings() },
            )
            FindDeviceDialog(
                show = showFindDeviceDialog && detailConnected,
                ringing = tier1State.value.findDeviceRinging,
                starting = tier1State.value.findDeviceStarting,
                wearingBlocked = isAnyEarbudWearing(displayWearStatus),
                inCallBlocked = isPhoneCallActive(context),
                onSetRinging = { setFindDevice(it) },
                onDismiss = { showFindDeviceDialog = false },
            )
            AppearanceDialog(
                show = spatialSwitchConfirmation != null,
                title = stringResource(R.string.spatial_hi_res_confirm_title),
                summary = stringResource(R.string.spatial_hi_res_confirm_summary),
                onDismissRequest = { spatialSwitchConfirmation = null },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppearanceButton(
                        text = stringResource(R.string.cancel),
                        onClick = { spatialSwitchConfirmation = null },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(),
                    )
                    AppearanceButton(
                        text = stringResource(R.string.confirm),
                        onClick = {
                            val request = spatialSwitchConfirmation
                            spatialSwitchConfirmation = null
                            if (request != null && detailConnected &&
                                earphoneAddresses.same(request.address, targetControlAddress())
                            ) {
                                sendSpatialAudioMode(request.address, request.mode, confirmed = true)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
        entry<Screen.About> {
            AppearanceDetailScaffold(
                title = stringResource(R.string.about),
                onBack = { backStack.closeScreen(Screen.About) },
                scrollBehavior = MiuixScrollBehavior(),
            ) { padding ->
                AboutPage(
                    modifier = Modifier.overScrollVertical(),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(),
                        bottom = padding.calculateBottomPadding() + pageBottomContentPadding,
                    ),
                )
            }
        }
        entry<Screen.ConnectionPopupSettings> { screen ->
            ConnectionPopupSettingsPage(
                settings = popupSettings,
                onBack = { backStack.closeScreen(screen) },
                startAtAppearance = screen.startAtAppearance,
            )
        }
        entry<Screen.SuperIslandSettings> {
            SuperIslandSettingsPage(
                islandMode = islandMode,
                onIslandModeChange = {
                    islandMode.value = it
                    ConfigManager.updateIslandMode(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.android.bluetooth")
                    broadcastConfigChanged(context, "com.xiaomi.bluetooth")
                },
                islandShowTimings = islandShowTimings,
                onIslandShowTimingsChange = {
                    islandShowTimings.value = it
                    ConfigManager.updateIslandShowTimings(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.android.bluetooth")
                },
                onBack = { backStack.closeScreen(Screen.SuperIslandSettings) },
            )
        }
        entry<Screen.DeviceInterconnectionSettings> {
            DeviceInterconnectionSettingsPage(
                device = settingsDevice,
                milinkCardFeatures = milinkCardFeatures,
                onMilinkCardFeaturesChange = {
                    milinkCardFeatures.value = it
                    ConfigManager.updateMilinkCardFeatures(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.milink.service")
                },
                fakeDeviceId = fakeDeviceId,
                onFakeDeviceIdChange = {
                    fakeDeviceId.value = it
                    ConfigManager.updateFakeDeviceId(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.android.bluetooth")
                    broadcastConfigChanged(context, "com.android.settings")
                    broadcastConfigChanged(context, "com.milink.service")
                    broadcastConfigChanged(context, "com.xiaomi.bluetooth")
                },
                onBack = { backStack.closeScreen(Screen.DeviceInterconnectionSettings) },
            )
        }
        entry<Screen.BehaviorSettings> {
            BehaviorSettingsPage(
                device = settingsDevice,
                autoSwitchAudioOutput = autoSwitchAudioOutput.value,
                onAutoSwitchAudioOutputChange = {
                    autoSwitchAudioOutput.value = it
                    ConfigManager.updateAutoSwitchAudioOutput(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.android.bluetooth")
                },
                autoGameMode = autoGameMode,
                onAutoGameModeChange = {
                    autoGameMode.value = it
                    ConfigManager.updateAutoGameMode(prefs, xposedService, it)
                    Intent(OppoPodsAction.ACTION_AUTO_GAME_MODE_CHANGED).apply {
                        setPackage("com.android.bluetooth")
                        putExtra("enabled", it)
                        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        context.sendBroadcast(this)
                    }
                },
                forceHeadsetIcon = forceHeadsetIcon,
                onForceHeadsetIconChange = {
                    forceHeadsetIcon.value = it
                    ConfigManager.updateForceHeadsetIcon(prefs, xposedService, it)
                    // 两个进程里的守卫都要立刻跟随开关：关掉时放行系统隐藏，打开时补一次点亮。
                    broadcastConfigChanged(context, "com.android.bluetooth")
                    broadcastConfigChanged(context, "com.xiaomi.bluetooth")
                },
                onBack = { backStack.closeScreen(Screen.BehaviorSettings) },
            )
        }
        entry<Screen.MiscellaneousSettings> {
            MiscellaneousSettingsPage(
                desktopIconHidden = desktopIconHidden,
                onDesktopIconHiddenChange = {
                    desktopIconHidden.value = it
                    setLauncherIconHidden(context, it)
                },
                logLevel = logLevel,
                onLogLevelChange = {
                    logLevel.value = it
                    ConfigManager.updateLogLevel(prefs, xposedService, it)
                    broadcastConfigChanged(context, "com.android.bluetooth")
                    broadcastConfigChanged(context, "com.milink.service")
                    broadcastConfigChanged(context, "com.xiaomi.bluetooth")
                },
                onBack = { backStack.closeScreen(Screen.MiscellaneousSettings) },
            )
        }
        entry<Screen.Theme> {
            ThemeSettingsPage(
                themeMode = themeMode.value,
                onThemeModeChange = onThemeModeChange,
                monetEnabled = accentMode.value == 1,
                onMonetChange = { onAccentModeChange(if (it) 1 else 0) },
                onBack = { backStack.closeScreen(Screen.Theme) },
                onOpenBlur = { backStack.openScreen(Screen.Theme, Screen.BlurEffects) },
                onOpenWallpaper = { backStack.openScreen(Screen.Theme, Screen.Wallpaper) },
            )
        }
        entry<Screen.BlurEffects> {
            BlurEffectSettingsPage(onBack = { backStack.closeScreen(Screen.BlurEffects) })
        }
        entry<Screen.Wallpaper> {
            WallpaperSettingsPage(onBack = { backStack.closeScreen(Screen.Wallpaper) })
        }
        entry<Screen.LeAudio> {
            AppearanceDetailScaffold(
                title = stringResource(R.string.le_audio_title),
                onBack = { backStack.closeScreen(Screen.LeAudio) },
                scrollBehavior = MiuixScrollBehavior(),
            ) { padding ->
                LeAudioSettingsPage(
                    modifier = Modifier
                        .overScrollVertical(),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(),
                        bottom = padding.calculateBottomPadding() + pageBottomContentPadding,
                    ),
                    config = leAudioConfig.value,
                    onConfigChange = {
                        val old = leAudioConfig.value
                        val updated = if (it.deviceAddresses != old.deviceAddresses || it.enabled != old.enabled) {
                            it.manualSelection().normalized()
                        } else it.normalized()
                        leAudioConfig.value = ConfigManager.updateLeAudio(context, prefs, xposedService, updated)
                        broadcastConfigChanged(context, "com.android.bluetooth")
                    },
                )
            }
        }
        entry<Screen.MoreEarphoneFeatures> { route ->
            EarphoneSubpageScaffold(R.string.earphone_more_features, onBack = { backStack.closeScreen(route) }) { padding ->
                val address = route.address.ifBlank { connectedDeviceAddress }
                if (!hookConnected.value || address.isBlank() || !earphoneAddresses.same(connectedDeviceAddress, address)) {
                    CalibrationUnavailable(padding)
                } else {
                    LaunchedEffect(address) {
                        if (displayCapabilities.tier1.firmwareInfoSupported) {
                            sendTier1Action(OppoPodsAction.ACTION_TIER1_FIRMWARE_QUERY, address)
                        }
                    }
                    MoreEarphoneFeaturesPage(
                        contentPadding = padding,
                        capability = displayCapabilities.calibration,
                        tier1Capabilities = displayCapabilities.tier1,
                        tier1State = tier1State.value,
                        autoSwitchAudioOutput = autoSwitchAudioOutput.value,
                        address = address,
                        name = displayTitle,
                        productId = remember(address, productId.value, displayTitle) {
                            PodArtworkDownload.identifyModel(context, productId.value, displayTitle)
                        },
                        color = artworkColor,
                        artworkPicker = artworkPicker,
                        earphone = earphonePrefs.value.firstOrNull { it.address.equals(address, ignoreCase = true) },
                        onSetFeatureSwitch = { featureId, enabled -> setFeatureSwitch(featureId, enabled) },
                        onSetSmartCall = { enabled -> setSmartCall(enabled) },
                        onSetPromptVolume = { volume -> setPromptVolume(volume) },
                        onAutoSwitchAudioOutputChange = {
                            autoSwitchAudioOutput.value = it
                            ConfigManager.updateAutoSwitchAudioOutput(prefs, xposedService, it)
                            broadcastConfigChanged(context, "com.android.bluetooth")
                        },
                        onOpenFitTest = { backStack.openScreen(route, Screen.FitTest(address)) },
                        onOpenHearing = { backStack.openScreen(route, Screen.Hearing(address)) },
                        onOpenDualDevices = { backStack.openScreen(route, Screen.DualDevices(address)) },
                        onOpenHeyMelody = { openHeyMelodyWithYield() },
                    )
                }
            }
        }
        entry<Screen.DualDevices> { route ->
            EarphoneSubpageScaffold(R.string.dual_devices_page_title, onBack = { backStack.closeScreen(route) }) { padding ->
                val address = route.address.ifBlank { connectedDeviceAddress }
                if (!hookConnected.value || address.isBlank() ||
                    !earphoneAddresses.same(connectedDeviceAddress, address)
                ) {
                    CalibrationUnavailable(padding)
                } else {
                    LaunchedEffect(address) {
                        queryDualDevices(address)
                    }
                    DualDevicesPage(
                        contentPadding = padding,
                        connected = true,
                        devices = tier1State.value.sourceDevices,
                        devicesKnown = tier1State.value.sourceDevicesKnown,
                        multiDeviceControlSupported = tier1State.value.multiDeviceControlSupported,
                        lastError = tier1State.value.multiDeviceLastError,
                        preferredDevice = tier1State.value.preferredDevice,
                        autoSwitchLink = tier1State.value.autoSwitchLinkEnabled,
                        autoSwitchAcknowledged = tier1State.value.autoSwitchAcknowledged,
                        priorityUnavailable = tier1State.value.priorityUnavailable,
                        dualDeviceConnection = dualDeviceConnection.value,
                        blockedByLe = moe.chenxy.oppopods.bluetooth.QuickLeAudio.blocksDual(
                            moe.chenxy.oppopods.ui.components.rememberAudioStatus(earphoneAddresses.controlAddress(address)),
                        ),
                        dualDeviceSupported = displayCapabilities.dualDeviceSupported,
                        tier1Capabilities = displayCapabilities.tier1,
                        onToggleDualDevice = { enabled ->
                            sendTier1Action(OppoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET, address) {
                                putExtra("enabled", enabled)
                            }
                        },
                        onToggleAutoSwitchLink = { setAutoSwitchLink(address, it) },
                        onRefresh = { queryDualDevices(address) },
                        onConnectDevice = { operateMultiConnect(address, 1, it) },
                        onDisconnectDevice = { operateMultiConnect(address, 2, it) },
                        onForgetDevice = { operateMultiConnect(address, 3, it) },
                        onSetPreferredDevice = { setPreferredDevice(address, it) },
                    )
                }
            }
        }
        entry<Screen.Protocol> { route ->
            EarphoneSubpageScaffold(R.string.audio_protocol, onBack = { backStack.closeScreen(route) }) { padding ->
                if (route.address != protocolAddress || control == null || !detailConnected || sppYielded.value) {
                    CalibrationUnavailable(padding)
                } else {
                    AudioProtocolPage(padding, control) {
                        backStack.openScreen(route, Screen.A2dpParameters(route.address, displayTitle))
                    }
                }
            }
        }
        entry<Screen.A2dpParameters> { route ->
            EarphoneSubpageScaffold(R.string.earphone_audio_parameters, onBack = { backStack.closeScreen(route) }) { padding ->
                if (detailConnected && !sppYielded.value && earphoneAddresses.same(connectedDeviceAddress, route.address)) {
                    A2dpParametersPage(padding, route.address, route.name, xposedService)
                } else CalibrationUnavailable(padding)
            }
        }
        entry<Screen.FitTest> { route ->
            val state = calibrationSnapshot.second.takeIf {
                hookConnected.value && connectedDeviceAddress == route.address &&
                    calibrationSnapshot.first == route.address
            }
            DisposableEffect(route.address) {
                onDispose { sendCalibrationCommand(context, route.address, CalibrationCommand.CANCEL) }
            }
            EarphoneSubpageScaffold(R.string.fit_detection_title, onBack = { backStack.closeScreen(route) }) { padding ->
                if (state == null) {
                    CalibrationUnavailable(padding)
                } else {
                    FitTestPage(
                        contentPadding = padding,
                        state = state,
                        supported = displayCapabilities.calibration.fitDetection,
                        onStart = { sendCalibrationCommand(context, route.address, CalibrationCommand.START_FIT) },
                        onCancel = { sendCalibrationCommand(context, route.address, CalibrationCommand.CANCEL) },
                    )
                }
            }
        }
        entry<Screen.Hearing> { route ->
            val state = calibrationSnapshot.second.takeIf {
                hookConnected.value && connectedDeviceAddress == route.address &&
                    calibrationSnapshot.first == route.address
            }
            EarphoneSubpageScaffold(R.string.hearing_title, onBack = { backStack.closeScreen(route) }) { padding ->
                if (state == null) {
                    CalibrationUnavailable(padding)
                } else {
                    HearingDevicePage(
                        address = route.address,
                        state = state,
                        capability = displayCapabilities.calibration,
                        contentPadding = padding,
                    )
                }
            }
        }
        entry<Screen.Equalizer> {
            AppearanceDetailScaffold(
                title = stringResource(R.string.eq_preset_title),
                onBack = { backStack.closeScreen(Screen.Equalizer) },
                scrollBehavior = MiuixScrollBehavior(),
            ) { padding ->
                if (!detailConnected) {
                    CalibrationUnavailable(padding)
                    return@AppearanceDetailScaffold
                }
                key(connectedDeviceAddress) {
                    EqualizerPage(
                        modifier = Modifier
                            .fillMaxSize()
                            .overScrollVertical(),
                        contentPadding = PaddingValues(
                            top = padding.calculateTopPadding(),
                            bottom = padding.calculateBottomPadding() + pageBottomContentPadding,
                        ),
                        builtInPresets = displayCapabilities.eqPresets,
                        devicePresets = eqDevicePresets.value,
                        selectedId = eqPreset.value,
                        customEqSupported = displayCapabilities.customEqSupported,
                        customEqFrequencies = displayCapabilities.customEqFrequencies,
                        customEqMaxPresets = displayCapabilities.customEqMaxPresets,
                        onSelectPreset = ::setEqPreset,
                        onSavePreset = ::saveEqPreset,
                        onDeletePreset = ::deleteEqPreset,
                    )
                }
            }
        }
        entry<Screen.EarControl> { route ->
            val address = route.address.ifBlank { connectedDeviceAddress }
            EarControlPage(
                contentPadding = PaddingValues(bottom = pageBottomContentPadding),
                connected = hookConnected.value && address.isNotBlank() && connectedDeviceAddress.equals(address, ignoreCase = true),
                legacyOnePlusBuds = moe.chenxy.oppopods.pods.GestureFunctionCodec.legacyTrackSelectors(
                    productId.value, displayTitle,
                ),
                capability = displayCapabilities.control,
                state = tier1State.value,
                onSetKeyFunctions = { setKeyFunctions(it) },
                onSetAncCycle = { type, mask -> setAncCycle(type, mask) },
                onSetLongPressVolume = { setFeatureSwitch(Tier1FeatureId.LONG_PRESS_VOLUME, it) },
                onSetTapLevel = { setTapLevel(it) },
                onBack = { backStack.closeScreen(route) },
            )
        }
        entry<Screen.PersonalNoise> { route ->
            val address = route.address.ifBlank { connectedDeviceAddress }
            PersonalNoisePage(
                contentPadding = PaddingValues(bottom = pageBottomContentPadding),
                connected = hookConnected.value && address.isNotBlank() && connectedDeviceAddress.equals(address, ignoreCase = true),
                minFirmVersion = displayCapabilities.tier1.personalNoiseMinFirmVersion,
                state = tier1State.value,
                onToggleEnabled = { setFeatureSwitch(Tier1FeatureId.PERSONAL_NOISE, it) },
                onStartCalibration = { sendPersonalNoiseAction(PersonalNoiseConst.ACTION_START) },
                onApplyExisting = { sendPersonalNoiseAction(PersonalNoiseConst.ACTION_APPLY_EXISTING) },
                onCancelCalibration = { sendPersonalNoiseAction(PersonalNoiseConst.ACTION_CANCEL) },
                onBack = { backStack.closeScreen(route) },
            )
        }
        entry<Screen.Diagnostics> {
            DiagnosticsPage(
                service = xposedService,
                bluetoothResponsive = bluetoothServiceResponsive,
                latestFeedbackId = latestFeedbackId,
                onFeedbackUploaded = { latestFeedbackId = it },
                onOpenRfcommDebug = { backStack.openScreen(Screen.Diagnostics, Screen.RfcommDebug) },
                showRestartScopeDialog = showRestartScopeDialog,
                restartingScopes = restartingScopes,
                onShowRestartScopeDialog = { showRestartScopeDialog = true },
                onDismissRestartScopeDialog = { showRestartScopeDialog = false },
                onRestartScopes = ::restartScopes,
                onBack = { backStack.closeScreen(Screen.Diagnostics) },
            )
        }
        entry<Screen.RfcommDebug> {
            var clearRfcommLogsRequest by remember { mutableIntStateOf(0) }

            AppearanceDetailScaffold(
                title = stringResource(R.string.diagnostics_rfcomm),
                onBack = { backStack.closeScreen(Screen.RfcommDebug) },
                scrollBehavior = MiuixScrollBehavior(),
                actions = {
                    GlassIconButton(onClick = { clearRfcommLogsRequest++ }) {
                        Icon(imageVector = MiuixIcons.Delete, contentDescription = "Clear logs")
                    }
                },
            ) { padding ->
                RfcommDebugPage(contentPadding = padding, clearRequest = clearRfcommLogsRequest)
            }
        }
    }

    val appearance = LocalAppearance.current
    val transition = remember(appearance) { appNavigationTransition { appearance.backDistance } }

    NavigationBackground {
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            transition = transition,
            effects = NavDisplayEffects(blockInputDuringTransition = true),
            onBack = {
                val current = backStack.lastOrNull() as? Screen
                if (current != null && current != Screen.Main) {
                    backStack.closeScreen(current)
                } else {
                    (context as? Activity)?.finish()
                }
            },
            content = navContent,
        )
    }
}

private data class BluetoothSummary(
    val enabled: Boolean,
    val bondedCount: Int,
    val hasPermission: Boolean,
)

@SuppressLint("MissingPermission")
private fun readBluetoothState(context: Context): BluetoothSummary {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    val hasPermission = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED
    return BluetoothSummary(
        enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false),
        bondedCount = if (hasPermission) runCatching { adapter?.bondedDevices?.size ?: 0 }.getOrDefault(0) else 0,
        hasPermission = hasPermission,
    )
}

private fun wearStateFromExtra(value: Int): WearState? {
    return WearState.fromValue(value)
}

private fun sendBluetoothModuleBroadcast(
    context: Context, action: String, address: String? = null, afterInit: Boolean = false,
) {
    listOf("com.android.bluetooth", "com.xiaomi.bluetooth").forEach { packageName ->
        Intent(action).apply {
            if (address != null) putExtra("address", address)
            if (afterInit) putExtra(OppoPodsAction.EXTRA_AFTER_UI_INIT, true)
            setPackage(packageName)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }
}

private fun isLauncherIconHidden(context: Context): Boolean {
    val component = ComponentName(context, "moe.chenxy.oppopods.LauncherActivity")
    val state = context.packageManager.getComponentEnabledSetting(component)
    return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
}

private fun setLauncherIconHidden(context: Context, hidden: Boolean) {
    val component = ComponentName(context, "moe.chenxy.oppopods.LauncherActivity")
    val state = if (hidden) {
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    } else {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
    context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
}

private fun broadcastConfigChanged(context: Context, packageName: String) {
    Intent(OppoPodsAction.ACTION_CONFIG_CHANGED).apply {
        setPackage(packageName)
        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        context.sendBroadcast(this)
    }
}
