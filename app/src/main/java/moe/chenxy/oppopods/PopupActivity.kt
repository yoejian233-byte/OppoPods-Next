package moe.chenxy.oppopods

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Bundle
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import moe.chenxy.oppopods.pods.NoiseOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.bluetooth.EXTRA_ADDRESS
import moe.chenxy.oppopods.pods.NoiseControlMode
import moe.chenxy.oppopods.pods.detectDeviceCapabilities
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.NotificationPopupBottom
import moe.chenxy.oppopods.ui.AppLocale
import moe.chenxy.oppopods.ui.AppTheme
import moe.chenxy.oppopods.ui.AppearanceSettings
import moe.chenxy.oppopods.ui.LocalAppearance
import moe.chenxy.oppopods.ui.matchesTargetEarphone
import moe.chenxy.oppopods.ui.readSpatialAudioMode
import moe.chenxy.oppopods.ui.writeSpatialAudioMode
import moe.chenxy.oppopods.ui.components.AncSwitch
import moe.chenxy.oppopods.ui.components.PodStatus
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import moe.chenxy.oppopods.utils.spatialHiResMessage
import moe.chenxy.oppopods.ui.components.AppearanceCard
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.popup.EarphonePopupBackdrop
import moe.chenxy.oppopods.ui.popup.EarphonePopupWindow
import moe.chenxy.oppopods.ui.popup.NotificationPopupVisibility
import moe.chenxy.oppopods.ui.popup.PopupSpatialAudioMenu
import moe.chenxy.oppopods.ui.popup.popupWallpaperGlass
import moe.chenxy.oppopods.ui.popup.rememberConnectionPopupSettings
import top.yukonga.miuix.kmp.glass.GlassDialogButtonDefaults
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

class PopupActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        AppLocale.rememberDeviceLocale(newBase)
        AppLocale.apply(newBase, newBase.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE).getInt("app_language", AppLocale.SYSTEM))
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        ConfigManager.refreshFromPrefs(prefs)
        val bluetoothDevice = intent.parcelableDevice("android.bluetooth.device.extra.DEVICE")
        val initialAddress = intent.getStringExtra("bluetoothaddress")?.takeIf { it.isNotBlank() }
            ?: bluetoothDevice?.address
        val initialDeviceName = intent.getStringExtra("device_name").orEmpty()

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.isNavigationBarContrastEnforced = false
        setContent {
            val colorSchemeMode = when (prefs.getInt("theme_mode", 0)) {
                1 -> ColorSchemeMode.Light
                2 -> ColorSchemeMode.Dark
                else -> ColorSchemeMode.System
            }
            val appearance = remember(prefs) { AppearanceSettings(prefs) }
            CompositionLocalProvider(LocalAppearance provides appearance) {
                AppTheme(
                    colorSchemeMode = colorSchemeMode,
                    accentMode = prefs.getInt("accent_mode", 0),
                    seedColor = Color(appearance.seedColor),
                ) {
                    PopupContent(
                        window = window,
                        initialAddress = initialAddress,
                        initialDeviceName = initialDeviceName,
                        onMore = {
                            val latestConfig = ConfigManager.refreshFromPrefs(prefs)
                            openMoreTarget(latestConfig.moreClickAction, bluetoothDevice)
                            finish()
                        },
                        onDone = { finish() }
                    )
                }
            }
        }
    }

    private fun openMoreTarget(action: Int, bluetoothDevice: BluetoothDevice?) {
        when (action) {
            ConfigManager.MORE_CLICK_HEYTAP -> openHeyTapOrModule()
            ConfigManager.MORE_CLICK_SYSTEM_SETTINGS -> openSystemSettings(bluetoothDevice)
            else -> openModule()
        }
    }

    private fun openModule() {
        startActivity(Intent(this, MainActivity::class.java))
    }

    private fun openHeyTapOrModule() {
        val intent = packageManager.getLaunchIntentForPackage("com.heytap.headset")
        if (intent != null) {
            // 释放单通道 SPP (0000079A)，避免欢律显示“未连接”
            sendBroadcast(
                Intent(moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction.ACTION_HEYTAP_SPP_YIELD_SET).apply {
                    putExtra(moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction.EXTRA_YIELDED, true)
                    putExtra("reason", "open_heytap_from_popup")
                    setPackage("com.android.bluetooth")
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                },
            )
            startActivity(intent)
        } else {
            openModule()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSystemSettings(bluetoothDevice: BluetoothDevice?) {
        if (bluetoothDevice == null) {
            openModule()
            return
        }
        val intent = Intent().apply {
            setClassName("com.android.settings", "com.android.settings.bluetooth.MiuiHeadsetActivity")
            putExtra("android.bluetooth.device.extra.DEVICE", bluetoothDevice)
            putExtra("bluetoothaddress", bluetoothDevice.address)
            putExtra("MIUI_HEADSET_SUPPORT", ConfigManager.fakeSupport())
            putExtra("COME_FROM", "MIUI_BLUETOOTH_SETTINGS")
            putExtra("DEVICE_ID", ConfigManager.fakeDeviceId())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure { openModule() }
    }

    private fun Intent.parcelableDevice(key: String): BluetoothDevice? {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(key, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(key)
        }
    }
}

@Composable
private fun PopupContent(
    window: Window,
    initialAddress: String?,
    initialDeviceName: String,
    onMore: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val visibility = remember { NotificationPopupVisibility() }

    val prefs = remember { context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE) }
    val settings = rememberConnectionPopupSettings(prefs)
    val popupBottom = remember(prefs) { NotificationPopupBottom.load(prefs) }
    val earphoneAddresses = remember(prefs) {
        EarphoneAddresses.decode(prefs.getStringSet("le_audio_classic_addresses", emptySet()).orEmpty())
    }

    val boundAddress = remember { mutableStateOf(initialAddress.orEmpty()) }
    val batteryParams = remember { mutableStateOf(BatteryParams()) }
    val ancMode = remember { mutableStateOf(NoiseControlMode.OFF) }
    val gameMode = remember { mutableStateOf(false) }
    var spatialMode by remember {
        mutableIntStateOf(readSpatialAudioMode(prefs, earphoneAddresses, boundAddress.value))
    }
    var lastSpatialBroadcastAddress by remember { mutableStateOf("") }
    val transparencyVocalEnhancement = remember { mutableStateOf(false) }
    val deviceName = remember { mutableStateOf(initialDeviceName) }
    val productId = remember { mutableStateOf<String?>(null) }
    remember { ConfigManager.refreshFromPrefs(prefs) }
    val capabilities = detectDeviceCapabilities(
        context = context,
        deviceName = deviceName.value,
        productId = productId.value,
    )

    fun resetVolatileState() {
        productId.value = null
        deviceName.value = ""
        ancMode.value = NoiseControlMode.OFF
        gameMode.value = false
        transparencyVocalEnhancement.value = false
        batteryParams.value = BatteryParams()
        spatialMode = ConfigManager.SPATIAL_AUDIO_OFF
        lastSpatialBroadcastAddress = ""
    }

    val broadcastReceiver = remember {
        object : BroadcastReceiver() {
            override fun onReceive(p0: Context?, p1: Intent?) {
                val intentAddress = p1?.getStringExtra("address")
                when (p1?.action) {
                    OppoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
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
                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        val params = p1.getParcelableExtra("status", BatteryParams::class.java) ?: return
                        batteryParams.value = params
                    }
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        val incomingAddress = intentAddress?.takeIf { it.isNotBlank() }
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, incomingAddress)) return
                        val addressSwitched = incomingAddress != null &&
                            (boundAddress.value.isBlank() || !earphoneAddresses.same(boundAddress.value, incomingAddress))
                        if (addressSwitched) {
                            if (boundAddress.value.isNotBlank()) {
                                resetVolatileState()
                            }
                            boundAddress.value = incomingAddress!!
                            if (!earphoneAddresses.same(lastSpatialBroadcastAddress, incomingAddress)) {
                                spatialMode = readSpatialAudioMode(prefs, earphoneAddresses, incomingAddress)
                            }
                        } else if (boundAddress.value.isNotBlank() &&
                            !earphoneAddresses.same(lastSpatialBroadcastAddress, boundAddress.value)
                        ) {
                            spatialMode = readSpatialAudioMode(prefs, earphoneAddresses, boundAddress.value)
                        }
                        val name = p1.getStringExtra("device_name")?.takeIf { it.isNotBlank() } ?: deviceName.value
                        productId.value = p1.getStringExtra("product_id")
                            ?: productId.value.takeIf { name == deviceName.value }
                        deviceName.value = name
                        visibility.requestOpen()
                    }
                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        resetVolatileState()
                        visibility.dismiss()
                    }
                    OppoPodsAction.ACTION_PODS_CONTROL_FAILURE -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        val rejected = p1.getBooleanExtra(OppoPodsAction.EXTRA_CONTROL_REJECTED, false)
                        android.widget.Toast.makeText(
                            context,
                            p1.spatialHiResMessage() ?: if (rejected) R.string.control_rejected else R.string.control_unconfirmed,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        gameMode.value = p1.getBooleanExtra("enabled", false)
                    }
                    OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        lastSpatialBroadcastAddress = intentAddress ?: boundAddress.value
                        spatialMode = writeSpatialAudioMode(
                            prefs, earphoneAddresses, lastSpatialBroadcastAddress,
                            p1.getIntExtra("mode", ConfigManager.SPATIAL_AUDIO_OFF)
                        )
                    }
                    OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                        transparencyVocalEnhancement.value = p1.getBooleanExtra("enabled", false)
                    }
                    OppoPodsAction.ACTION_PODS_ARTWORK_COLOR -> {
                        if (!matchesTargetEarphone(earphoneAddresses, boundAddress.value, intentAddress)) return
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        context.registerReceiver(broadcastReceiver, IntentFilter().apply {
            addAction(OppoPodsAction.ACTION_PODS_ANC_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_BATTERY_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_CONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_CONTROL_FAILURE)
            addAction(OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_ARTWORK_COLOR)
        }, Context.RECEIVER_EXPORTED)

        context.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_UI_INIT).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        context.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })

        onDispose {
            try { context.unregisterReceiver(broadcastReceiver) } catch (_: Exception) {}
        }
    }

    LaunchedEffect(visibility.waiting) {
        if (visibility.waiting) {
            delay(500)
            visibility.requestOpen()
        }
    }
    LaunchedEffect(visibility.isOpen) {
        while (visibility.isOpen) {
            delay(15_000)
            if (visibility.isOpen) {
                context.sendBroadcast(Intent(OppoPodsAction.ACTION_REFRESH_STATUS).apply {
                    setPackage("com.android.bluetooth")
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                })
            }
        }
    }
    LaunchedEffect(visibility.closed) {
        if (visibility.closed) onDone()
    }

    fun Intent.targetPopupEarphone() {
        val address = boundAddress.value
        if (address.isNotBlank()) putExtra(EXTRA_ADDRESS, earphoneAddresses.controlAddress(address) ?: address)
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
            targetPopupEarphone()
            putExtra("status", status)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun setGameMode(enabled: Boolean) {
        Intent(OppoPodsAction.ACTION_GAME_MODE_SET).apply {
            targetPopupEarphone()
            putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun setTransparencyVocalEnhancement(enabled: Boolean) {
        transparencyVocalEnhancement.value = enabled
        Intent(OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET).apply {
            targetPopupEarphone()
            putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            context.sendBroadcast(this)
        }
    }

    fun setSpatialMode(mode: Int) {
        val savedMode = mode.coerceIn(ConfigManager.SPATIAL_AUDIO_OFF, ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING)
        context.sendBroadcast(Intent(OppoPodsAction.ACTION_SPATIAL_AUDIO_SET).apply {
            targetPopupEarphone()
            putExtra("mode", savedMode)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showsSpatialAudioMenu =
        popupBottom == NotificationPopupBottom.SpatialAudio && capabilities.spatialAudioSupported
    EarphonePopupBackdrop(window, settings, show = visibility.show && !settings.loading) {
        if (!settings.loading) {
            if (visibility.show) SideEffect(visibility::onWindowShown)
            EarphonePopupWindow(
                settings = settings,
                show = visibility.show,
                onDismiss = visibility::dismiss,
                onDismissFinished = visibility::onDismissFinished,
                maxWidth = if (isLandscape) 560.dp else 420.dp,
            ) { wallpaper ->
                PopupSpatialAudioMenu(
                    enabled = showsSpatialAudioMenu,
                    selectedMode = spatialMode,
                    onModeChange = ::setSpatialMode,
                    settings = settings,
                    wallpaper = wallpaper,
                ) { bodyModifier, spatialAudioDropdown ->
                    val bottomArea: (@Composable (Modifier) -> Unit)? = when (popupBottom) {
                        NotificationPopupBottom.None -> null
                        NotificationPopupBottom.GameMode -> if (capabilities.gameModeSupported) {
                            { modifier ->
                                PopupGameMode(gameMode.value, ::setGameMode, isLandscape, modifier)
                            }
                        } else {
                            null
                        }
                        NotificationPopupBottom.SpatialAudio -> when {
                            capabilities.spatialAudioSupported -> { modifier ->
                                AppearanceCard(modifier = modifier) { spatialAudioDropdown() }
                            }
                            capabilities.spatialSoundSwitchSupported -> { modifier ->
                                AppearanceCard(modifier = modifier) {
                                    SwitchPreference(
                                        title = stringResource(R.string.spatial_sound),
                                        checked = spatialMode != ConfigManager.SPATIAL_AUDIO_OFF,
                                        onCheckedChange = {
                                            setSpatialMode(if (it) ConfigManager.SPATIAL_AUDIO_FIXED else ConfigManager.SPATIAL_AUDIO_OFF)
                                        },
                                    )
                                }
                            }
                            else -> null
                        }
                    }
                    val card = Modifier.fillMaxWidth().popupWallpaperGlass(wallpaper, settings, 20.dp)
                    val button = Modifier.popupWallpaperGlass(wallpaper, settings, GlassDialogButtonDefaults.CornerRadius)
                    Column(
                        modifier = bodyModifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = deviceName.value.ifEmpty { stringResource(R.string.app_name) },
                            modifier = Modifier.fillMaxWidth(),
                            style = MiuixTheme.textStyles.title2,
                            color = MiuixTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        if (isLandscape) {
                            LandscapePopupBody(
                                batteryParams = batteryParams.value,
                                ancSupported = capabilities.ancSupported,
                                ancMode = ancMode.value,
                                transparencyVocalEnhancement = transparencyVocalEnhancement.value,
                                onAncModeChange = ::setAncMode,
                                onTransparencyVocalEnhancementChange = ::setTransparencyVocalEnhancement,
                                onMore = onMore,
                                onDone = visibility::dismiss,
                                noiseOptions = capabilities.control.noise,
                                card = card,
                                button = button,
                                bottomArea = bottomArea,
                            )
                        } else {
                            PortraitPopupBody(
                                batteryParams = batteryParams.value,
                                ancSupported = capabilities.ancSupported,
                                ancMode = ancMode.value,
                                transparencyVocalEnhancement = transparencyVocalEnhancement.value,
                                onAncModeChange = ::setAncMode,
                                onTransparencyVocalEnhancementChange = ::setTransparencyVocalEnhancement,
                                onMore = onMore,
                                onDone = visibility::dismiss,
                                noiseOptions = capabilities.control.noise,
                                card = card,
                                button = button,
                                bottomArea = bottomArea,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupGameMode(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    landscape: Boolean,
    modifier: Modifier,
) {
    if (!landscape) {
        AppearanceCard(modifier = modifier) {
            SwitchPreference(
                title = stringResource(R.string.game_mode),
                summary = stringResource(R.string.game_mode_summary),
                checked = enabled,
                onCheckedChange = onChange,
            )
        }
        return
    }

    val color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer
    val content = if (enabled) Color.White else MiuixTheme.colorScheme.onSurfaceContainer
    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(color = color, contentColor = content),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = { onChange(!enabled) },
        onLongPress = {},
    ) {
        Text(
            text = stringResource(R.string.game_mode),
            color = content,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PortraitPopupBody(
    batteryParams: BatteryParams,
    ancSupported: Boolean = true,
    ancMode: NoiseControlMode,
    transparencyVocalEnhancement: Boolean,
    onAncModeChange: (NoiseControlMode) -> Unit,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit,
    onMore: () -> Unit,
    onDone: () -> Unit,
    noiseOptions: NoiseOptions,
    card: Modifier,
    button: Modifier,
    bottomArea: (@Composable (Modifier) -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        AppearanceCard(modifier = card) {
            PodStatus(
                batteryParams,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
            )
        }
        if (ancSupported) {
            Spacer(modifier = Modifier.height(12.dp))
            AppearanceCard(modifier = card) {
                AncSwitch(
                    ancStatus = ancMode,
                    onAncModeChange = onAncModeChange,
                    noiseOptions = noiseOptions,
                    transparencyVocalEnhancement = transparencyVocalEnhancement,
                    onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange
                )
            }
        }
        if (bottomArea != null) {
            Spacer(modifier = Modifier.height(12.dp))
            bottomArea(card)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppearanceButton(
                text = stringResource(R.string.more),
                onClick = onMore,
                modifier = Modifier.weight(1f).then(button)
            )
            AppearanceButton(
                text = stringResource(R.string.done),
                onClick = onDone,
                modifier = Modifier.weight(1f).then(button)
            )
        }
    }
}

@Composable
private fun LandscapePopupBody(
    batteryParams: BatteryParams,
    ancSupported: Boolean = true,
    ancMode: NoiseControlMode,
    transparencyVocalEnhancement: Boolean,
    onAncModeChange: (NoiseControlMode) -> Unit,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit,
    onMore: () -> Unit,
    onDone: () -> Unit,
    noiseOptions: NoiseOptions,
    card: Modifier,
    button: Modifier,
    bottomArea: (@Composable (Modifier) -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(min = 560.dp)
            .height(if (ancSupported) 240.dp else 172.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(0.60f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center
        ) {
            AppearanceCard(modifier = card) {
                PodStatus(
                    batteryParams,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    compact = true
                )
            }
            if (ancSupported) {
                Spacer(modifier = Modifier.height(8.dp))
                AppearanceCard(modifier = card) {
                    AncSwitch(
                        ancMode,
                        onAncModeChange = onAncModeChange,
                        compact = true,
                        noiseOptions = noiseOptions,
                        transparencyVocalEnhancement = transparencyVocalEnhancement,
                        onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(0.40f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center
        ) {
            if (bottomArea != null) {
                bottomArea(card)
                Spacer(modifier = Modifier.height(6.dp))
            }
            AppearanceButton(
                text = stringResource(R.string.more),
                onClick = onMore,
                modifier = Modifier.fillMaxWidth().then(button)
            )
            Spacer(modifier = Modifier.height(6.dp))
            AppearanceButton(
                text = stringResource(R.string.done),
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().then(button)
            )
        }
    }
}
