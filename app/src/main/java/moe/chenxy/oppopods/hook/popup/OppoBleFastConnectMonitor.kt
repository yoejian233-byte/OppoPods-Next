package moe.chenxy.oppopods.hook.popup

import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.app.KeyguardManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.Log
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

/**
 * Low-latency OPPO FastConnect BLE advertisement watcher inside `com.xiaomi.bluetooth`.
 *
 * Strictly matches bonded/configured OPPO devices, pauses completely while screen is off/locked,
 * boosts to `SCAN_MODE_LOW_LATENCY` briefly on unlock, connection and case opening, and runs
 * hardware-filtered `SCAN_MODE_BALANCED` while screen is unlocked and idle.
 */
@SuppressLint("MissingPermission")
internal class OppoBleFastConnectMonitor(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val activePopupAddress: () -> String?,
    private val visibleTicket: (String) -> String?,
    private val onBoxClosed: (address: String, reason: String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val verifying = mutableMapOf<String, Long>()
    private val tracker = BleCoverTransitionTracker(reopenCooldownMs = 1_500L)

    private val scanRecovery = ScanRecovery()
    private val scanRetry = Runnable { refreshScanState("registration_retry") }
    private var registered = false
    private var scanning = false
    private var currentScanMode = -1
    private val boost = BleScanBoost()
    private var bondedLookup = emptyMap<String, BondedTarget>()
    private var lastBondedRefreshMs = 0L
    private var activeScanner: BluetoothLeScanner? = null

    private data class BondedTarget(
        val device: BluetoothDevice,
        val displayName: String,
    )

    private val filters: List<ScanFilter> by lazy {
        listOf(
            ScanFilter.Builder().setManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO, ByteArray(0)).build(),
            ScanFilter.Builder().setManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_ONEPLUS, ByteArray(0)).build(),
        )
    }

    private val highDutyTimeoutRunnable = Runnable { refreshScanState("high_duty_elapsed") }
    private val scanLeaseRefreshRunnable = Runnable {
        if (scanning) {
            stopScanning("lease_refresh", clearBoost = false)
            refreshScanState("lease_refresh")
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    stopScanning("screen_off")
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    boost.onUnlock(SystemClock.elapsedRealtime())
                    refreshScanState(intent.action ?: "screen_wake")
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state != BluetoothAdapter.STATE_ON) {
                        stopScanning("bt_state_$state")
                    } else {
                        invalidateBondedCache()
                        refreshScanState("bt_on")
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    invalidateBondedCache()
                    refreshScanState("bond_changed")
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev = intent.getParcelableExtra("android.bluetooth.device.extra.DEVICE", BluetoothDevice::class.java)
                    val target = resolveBondedByAddress(dev?.address)
                    if (target != null) {
                        if (intent.getIntExtra("android.bluetooth.device.extra.TRANSPORT", BluetoothDevice.TRANSPORT_AUTO)
                            != BluetoothDevice.TRANSPORT_LE
                        ) tracker.onClassicConnected(target.device.address, SystemClock.elapsedRealtime())
                        boost.onAclConnected(SystemClock.elapsedRealtime())
                        refreshScanState("acl_connected")
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (result in results) {
                handleScanResult(result)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            if (scanning) retryScan("code=$errorCode", errorCode == SCAN_FAILED_SCANNING_TOO_FREQUENTLY)
        }
    }

    private fun retryScan(reason: String, throttled: Boolean = false) {
        scanning = false
        currentScanMode = -1
        activeScanner = null
        handler.removeCallbacks(scanLeaseRefreshRunnable)
        handler.removeCallbacks(scanRetry)
        val delay = scanRecovery.nextDelay(throttled)
        handler.postDelayed(scanRetry, delay)
        Log.w(TAG, "OPPO BLE scan failed $reason, retry in ${delay}ms")
    }

    fun start() {
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            context.registerReceiver(stateReceiver, filter, Context.RECEIVER_EXPORTED)
            registered = true
        }
        invalidateBondedCache()
        boost.onUnlock(SystemClock.elapsedRealtime())
        refreshScanState("init")
    }

    fun onConfigChanged() {
        invalidateBondedCache()
        refreshScanState("config_changed")
    }

    fun onPopupRequested(address: String) {
        boost.onOpening(address, SystemClock.elapsedRealtime())
        refreshScanState("popup_requested")
    }

    fun onPopupWindowAttached(address: String) {
        boost.onWindowAttached(address, SystemClock.elapsedRealtime())
        if (scanning) refreshScanState("popup_attached")
    }

    fun onPopupClosedExternally(address: String?, reason: String) {
        if (!address.isNullOrBlank()) {
            if (reason.contains("closed")) {
                tracker.markClosedExternally(address, SystemClock.elapsedRealtime())
            }
        }
        refreshScanState("popup_closed_$reason")
    }

    fun confirmReopen(address: String, reopenedAtMs: Long, requestAtMs: Long): Boolean =
        tracker.confirmReopen(address, reopenedAtMs, requestAtMs)

    fun wasRecentlyClosed(address: String): Boolean =
        tracker.wasRecentlyClosed(address, SystemClock.elapsedRealtime(), windowMs = 600L)

    private fun refreshScanState(reason: String) {
        val config = ConfigManager.refreshFromPrefs(prefs)
        if (config.popupMode == ConfigManager.POPUP_MODE_OFF) {
            stopScanning("popup_off")
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            stopScanning("adapter_disabled")
            return
        }
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (power == null || !power.isInteractive || keyguard == null || keyguard.isKeyguardLocked) {
            stopScanning("screen_off_or_locked")
            return
        }
        val targets = ensureBondedTargets(adapter)
        if (targets.isEmpty()) {
            stopScanning("no_bonded_oppo")
            return
        }
        // A new event can shorten as well as extend the deadline without changing mode.
        // Respect registration backoff even if a second case opens during the wait.
        if (handler.hasCallbacks(scanRetry)) return
        val remaining = boost.remainingMs(SystemClock.elapsedRealtime())
        handler.removeCallbacks(highDutyTimeoutRunnable)
        val desiredMode = if (remaining > 0L) {
            handler.postDelayed(highDutyTimeoutRunnable, remaining)
            ScanSettings.SCAN_MODE_LOW_LATENCY
        } else {
            ScanSettings.SCAN_MODE_BALANCED
        }
        if (scanning && currentScanMode == desiredMode) return

        val scanner = adapter.bluetoothLeScanner ?: run {
            retryScan("scanner unavailable reason=$reason")
            return
        }
        if (scanning) {
            stopScanning("mode_switch_$desiredMode", clearBoost = false)
        }
        val settings = ScanSettings.Builder()
            .setScanMode(desiredMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setReportDelay(0L)
            .build()
        handler.removeCallbacks(scanRetry)
        runCatching {
            scanner.startScan(filters, settings, scanCallback)
            activeScanner = scanner
            scanning = true
            currentScanMode = desiredMode
            handler.removeCallbacks(scanLeaseRefreshRunnable)
            handler.postDelayed(scanLeaseRefreshRunnable, SCAN_LEASE_MS)
            Log.d(TAG, "OPPO BLE scan started mode=$desiredMode targets=${targets.size} reason=$reason")
        }.onFailure {
            retryScan(it.javaClass.simpleName)
        }
    }

    private fun stopScanning(reason: String, clearBoost: Boolean = true) {
        if (clearBoost) {
            boost.clear()
            handler.removeCallbacks(highDutyTimeoutRunnable)
        }
        handler.removeCallbacks(scanRetry)
        handler.removeCallbacks(scanLeaseRefreshRunnable)
        val scanner = activeScanner ?: context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanning && scanner != null) {
            runCatching { scanner.stopScan(scanCallback) }
                .onFailure { Log.w(TAG, "stopScan error reason=$reason", it) }
            Log.d(TAG, "OPPO BLE scan stopped reason=$reason")
        }
        scanning = false
        currentScanMode = -1
    }

    private fun handleScanResult(result: ScanResult) {
        if (!scanning) return
        scanRecovery.reset()
        val record = result.scanRecord ?: return
        val mfgOppo = record.getManufacturerSpecificData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO)
        val frame = when {
            mfgOppo != null -> OppoBleFastConnectParser.parseManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_OPPO, mfgOppo)
            else -> {
                val mfgOnePlus = record.getManufacturerSpecificData(OppoBleFastConnectParser.MANUFACTURER_ID_ONEPLUS)
                OppoBleFastConnectParser.parseManufacturerData(OppoBleFastConnectParser.MANUFACTURER_ID_ONEPLUS, mfgOnePlus)
            }
        } ?: return

        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val matched = resolveMatchedBondedTarget(adapter, result, frame) ?: return

        val received = SystemClock.elapsedRealtime()
        val now = (result.timestampNanos / 1_000_000L).takeIf { it in 1L..received } ?: received
        val effectiveOpen = if (frame.isBoxClose(matched.displayName)) false else frame.isBoxOpen
        if (effectiveOpen == true && result.rssi < MIN_OPEN_RSSI) return
        val event = tracker.onFrame(
            address = matched.device.address,
            boxOpen = effectiveOpen,
            nowMs = now,
            isPopupCurrentlyOpen = matched.device.address.equals(activePopupAddress(), ignoreCase = true) &&
                !verifying.containsKey(matched.device.address),
        )
        if (event == BleCoverTransitionTracker.Event.NONE) return

        Log.i(
            TAG,
            "OPPO BLE $event addr=${matched.device.address} name=${matched.displayName} pid=${frame.productId} " +
                "flags=0x${frame.flagMask.toString(16)} status=${frame.earbudsStatus} " +
                "rssi=${result.rssi} callbackDelayMs=${received - now} scanMode=$currentScanMode"
        )

        when (event) {
            BleCoverTransitionTracker.Event.BOX_OPENED -> {
                // Plan A: BLE only wakes RFCOMM early; connected RFCOMM launches the popup with authoritative data.
                boost.onOpening(matched.device.address, received)
                verifying.remove(matched.device.address)
                sendCaseEdge(matched.device, OppoPodsAction.ACTION_BLE_PRECONNECT_HINT, now)
                refreshScanState("box_opened")
            }
            BleCoverTransitionTracker.Event.BOX_CLOSED -> {
                val address = matched.device.address
                val ticket = visibleTicket(address)
                if (ticket == null) {
                    // A pending window must be revoked synchronously, before UI creation.
                    onBoxClosed(address, "ble_box_closed")
                    sendCaseEdge(matched.device, OppoPodsAction.ACTION_BLE_CASE_CLOSED, now)
                } else {
                    verifying[address] = now
                    fun finish(open: Boolean) {
                        if (verifying[address] != now) return
                        verifying.remove(address)
                        if (visibleTicket(address) != ticket || !tracker.isCurrentClose(address, now)) return
                        if (open) {
                            tracker.rejectBleClose(address, now, SystemClock.elapsedRealtime())
                        } else {
                            onBoxClosed(address, "ble_box_closed")
                        }
                    }
                    val receiver = object : android.os.ResultReceiver(handler) {
                        override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                            finish(resultCode == 1)
                        }
                    }
                    handler.postDelayed({ finish(false) }, 380L)
                    sendCaseEdge(matched.device, OppoPodsAction.ACTION_BLE_CASE_CLOSED, now, receiver)
                }
            }
            BleCoverTransitionTracker.Event.NONE -> Unit
        }
    }

    private fun sendCaseEdge(
        device: BluetoothDevice, action: String, elapsedMs: Long, check: android.os.ResultReceiver? = null,
    ) {
        val hintIntent = Intent(action).apply {
            putExtra(OppoPodsAction.EXTRA_CASE_EDGE_TIME, elapsedMs)
            if (check != null) putExtra(OppoPodsAction.EXTRA_COVER_CHECK, check)
            setPackage(ANDROID_BT_PACKAGE)
            putExtra("device", device)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching {
            context.sendBroadcast(
                hintIntent,
                null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            )
        }.onFailure {
            Log.w(TAG, "failed sending BLE case event", it)
        }
    }

    private fun resolveMatchedBondedTarget(
        adapter: BluetoothAdapter,
        result: ScanResult,
        frame: OppoBleFastConnectParser.Frame,
    ): BondedTarget? {
        val map = ensureBondedTargets(adapter)
        if (map.isEmpty()) return null

        val directAddr = result.device?.address?.uppercase()
        if (directAddr != null) {
            map[directAddr]?.let { return it }
        }
        for (candidateMac in frame.candidateMacAddresses()) {
            map[candidateMac.uppercase()]?.let { return it }
        }
        return null
    }

    private fun resolveBondedByAddress(address: String?): BondedTarget? {
        if (address.isNullOrBlank()) return null
        return bondedLookup[address.uppercase()]
    }

    private fun invalidateBondedCache() {
        lastBondedRefreshMs = 0L
    }

    private fun ensureBondedTargets(adapter: BluetoothAdapter): Map<String, BondedTarget> {
        val now = SystemClock.elapsedRealtime()
        if (lastBondedRefreshMs > 0L && now - lastBondedRefreshMs < BONDED_CACHE_TTL_MS) {
            return bondedLookup
        }
        val bondedDevices = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val savedPrefs = runCatching { PodImagePrefs.load(prefs) }.getOrDefault(emptyList())
        val savedAddresses = savedPrefs.map { it.address.uppercase() }.toSet()
        val mappingEntries = runCatching {
            prefs.getStringSet(LE_AUDIO_ADDRESSES_PREF, emptySet()).orEmpty()
        }.getOrDefault(emptySet())
        val addressMappings = EarphoneAddresses.decode(mappingEntries)

        val classicByAddress = bondedDevices.associateBy { it.address.uppercase() }
        val nonLeBondedByName = bondedDevices
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE && !it.name.isNullOrBlank() }
            .associateBy { it.name!!.trim().uppercase() }
        val result = mutableMapOf<String, BondedTarget>()

        for (device in bondedDevices) {
            val addr = device.address.uppercase()
            val mappedControl = addressMappings.controlAddress(addr)?.uppercase()
            val sameNameClassic = device.name?.trim()?.uppercase()?.let { nonLeBondedByName[it] }
            val isKnownOppo = isOppoEarphoneName(device.name, context) ||
                addr in savedAddresses ||
                (mappedControl != null && mappedControl in savedAddresses)
            if (!isKnownOppo) continue

            val canonicalDevice = mappedControl?.let { classicByAddress[it] }
                ?: sameNameClassic?.takeIf { device.type == BluetoothDevice.DEVICE_TYPE_LE }
                ?: device
            val displayName = canonicalDevice.name?.takeIf { it.isNotBlank() }
                ?: device.name?.takeIf { it.isNotBlank() }
                ?: savedPrefs.firstOrNull { it.address.equals(canonicalDevice.address, ignoreCase = true) }?.name
                ?: "OPPO Earphones"
            result[addr] = BondedTarget(canonicalDevice, displayName)
            result[canonicalDevice.address.uppercase()] = BondedTarget(canonicalDevice, displayName)
        }

        bondedLookup = result
        lastBondedRefreshMs = now
        return result
    }

    companion object {
        private const val TAG = "OppoPods-BleFastConnect"
        private const val ANDROID_BT_PACKAGE = "com.android.bluetooth"
        private const val LE_AUDIO_ADDRESSES_PREF = "le_audio_classic_addresses"
        private const val MIN_OPEN_RSSI = -82
        private const val BONDED_CACHE_TTL_MS = 10_000L
        private const val SCAN_LEASE_MS = 20 * 60 * 1000L
    }
}
