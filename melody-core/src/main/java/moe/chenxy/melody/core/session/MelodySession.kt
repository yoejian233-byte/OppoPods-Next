package moe.chenxy.melody.core.session

import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.catalog.WhitelistDeviceConfig
import moe.chenxy.melody.core.protocol.AsyncNotificationEvent
import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoPacketFactory
import moe.chenxy.melody.core.protocol.OpoProtocolCodec
import moe.chenxy.melody.core.protocol.OpoV1FrameDecoder
import moe.chenxy.melody.core.protocol.OpoV1Framer
import moe.chenxy.melody.core.protocol.ProtocolRegistry
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 会话生命周期与状态变更监听接口。
 */
interface MelodySessionListener {
    fun onConnected(address: String, state: MelodyDeviceState) {}
    fun onDisconnected(address: String, reason: Throwable?) {}
    fun onStateChanged(address: String, state: MelodyDeviceState) {}
    fun onPacketReceived(address: String, packet: OpoPacket) {}
    fun onNotification(address: String, event: AsyncNotificationEvent) {}
}

/**
 * 单台耳机的独立 OPOv1 会话实例。
 *
 * 每台设备严格独占：
 * - 独立的底层 [MelodyTransport] 链路；
 * - 独立的 [OpoV1FrameDecoder] 帧解码状态机；
 * - 独立的收发线程（RX 线程 + 串行 TX 线程）；
 * - 独立的 [MelodyDeviceState] 不可变状态快照；
 * - 通过规范化 [address] 隔离的 `seq` 序号、协议位图与请求超时跟踪队列。
 */
class MelodySession(
    rawAddress: String,
    initialDeviceName: String = "",
    private val transport: MelodyTransport,
    private val packetFactory: OpoPacketFactory,
    private val protocolRegistry: ProtocolRegistry,
    private val timeoutTracker: TimeoutTracker,
    private val catalog: WhitelistCatalog? = null,
    private val listener: MelodySessionListener? = null,
    private val requestTimeoutMs: Long = TimeoutTracker.DEFAULT_TIMEOUT_MS,
) : Closeable {

    val address: String = MacAddressKey.normalize(rawAddress)

    private val frameDecoder = OpoV1FrameDecoder()
    private val stateLock = Any()
    private val stateRef = AtomicReference(
        MelodyDeviceState(
            address = address,
            deviceName = initialDeviceName,
        ),
    )

    private val pendingCallbacks = ConcurrentHashMap<Int, (OpoPacket) -> Unit>()
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    private val txExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Melody-TX-$address").apply { isDaemon = true }
    }

    @Volatile
    private var rxThread: Thread? = null

    /** 当前设备不可变状态快照。 */
    val state: MelodyDeviceState
        get() = stateRef.get()

    /** 是否已连接且未关闭。 */
    val isConnected: Boolean
        get() = !closed.get() && stateRef.get().connected && transport.isOpen

    /**
     * 建立底层连接并启动独立收发线程。
     *
     * @param sendHandshake 是否在连上后自动发送标准握手查询（`0x0101`/`0x0100`/`0x0103`/`0x010B`/`0x010D`/`0x0200`）
     */
    @Throws(IOException::class)
    fun start(sendHandshake: Boolean = true) {
        if (closed.get()) throw IOException("会话 $address 已关闭，无法重复启动")
        if (!started.compareAndSet(false, true)) return

        try {
            transport.connect()
        } catch (t: Throwable) {
            started.set(false)
            runCatching { transport.close() }
            throw (t as? IOException) ?: IOException("连接 $address 失败", t)
        }

        val connectedSnapshot = updateState {
            copy(connected = true, lastUpdatedAt = System.currentTimeMillis())
        }
        listener?.onConnected(address, connectedSnapshot)
        listener?.onStateChanged(address, connectedSnapshot)

        val thread = Thread(::readLoop, "Melody-RX-$address").apply {
            isDaemon = true
        }
        rxThread = thread
        thread.start()

        if (sendHandshake) {
            sendInitialHandshake()
        }
    }

    /**
     * 发送标准连接初始化握手指令组。
     */
    fun sendInitialHandshake() {
        sendRawPacket(OpoProtocolCodec.buildMtuRequest(seq = packetFactory.nextSeq(address)))
        sendCommand(OpoCmd.QUERY_PROTOCOL_BITMAP)
        sendCommand(OpoCmd.QUERY_PRODUCT_ID)
        sendCommand(OpoCmd.QUERY_COLOR_ID)
        sendCommand(
            OpoCmd.QUERY_FEATURE_SWITCH,
            OpoProtocolCodec.buildFeatureQuery().payload,
        )
        sendCommand(OpoCmd.QUERY_NOTIFY_CAPABILITY)
        sendCommand(OpoCmd.QUERY_CODEC_LIST)
        sendCommand(OpoCmd.QUERY_CURRENT_CODEC)
        sendCommand(OpoCmd.QUERY_MULTI_CONNECT_DEVICES)
        sendCommand(OpoCmd.QUERY_PRIORITY_DEVICE, byteArrayOf(0x02))
        sendCommand(OpoCmd.QUERY_FIRMWARE)
    }

    /**
     * 构造并发送命令包，按该设备独立的 `seq` 计数器与当前协商 MTU 编码分帧。
     */
    fun sendCommand(
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        trackTimeout: Boolean = true,
        timeoutMs: Long = requestTimeoutMs,
        onResponse: ((OpoPacket) -> Unit)? = null,
    ): OpoPacket {
        val packet = packetFactory.create(address, cmd, payload)
        return sendRawPacket(
            packet = packet,
            trackTimeout = trackTimeout,
            timeoutMs = timeoutMs,
            onResponse = onResponse,
        )
    }

    /**
     * 发送命令并返回将在收到对应 `seq` 响应（或超时伪造 `[0x06]` 响应）时完成的 [CompletableFuture]。
     */
    fun sendCommandAsync(
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        timeoutMs: Long = requestTimeoutMs,
    ): CompletableFuture<OpoPacket> {
        val future = CompletableFuture<OpoPacket>()
        sendCommand(
            cmd = cmd,
            payload = payload,
            trackTimeout = true,
            timeoutMs = timeoutMs,
            onResponse = { response -> future.complete(response) },
        )
        return future
    }

    /**
     * 直接发送已构造好的 [OpoPacket]。
     */
    fun sendRawPacket(
        packet: OpoPacket,
        trackTimeout: Boolean = true,
        timeoutMs: Long = requestTimeoutMs,
        onResponse: ((OpoPacket) -> Unit)? = null,
    ): OpoPacket {
        if (closed.get()) {
            onResponse?.invoke(
                OpoPacket(
                    cmd = packet.baseCmd or OpoPacket.RESPONSE_MASK,
                    seq = packet.seq,
                    payload = byteArrayOf(TimeoutTracker.STATUS_TIMEOUT),
                ),
            )
            return packet
        }

        val reqKey = packet.requestKey
        if (onResponse != null) {
            pendingCallbacks[reqKey] = onResponse
        }
        if (trackTimeout) {
            timeoutTracker.track(address, packet, timeoutMs) { timeoutPacket ->
                val cb = pendingCallbacks.remove(reqKey)
                cb?.invoke(timeoutPacket)
            }
        }

        val currentMtu = stateRef.get().mtu
        val frames = OpoV1Framer.encode(packet, currentMtu)
        txExecutor.execute {
            if (closed.get()) return@execute
            try {
                for (frame in frames) {
                    transport.write(frame)
                }
            } catch (e: IOException) {
                closeWithReason(e)
            }
        }
        return packet
    }

    /**
     * 查询当前设备是否支持某协议命令（基于 `0x8100` 位图）。
     */
    fun isCommandSupported(cmd: Int): Boolean =
        protocolRegistry.isCommandSupported(address, cmd)

    /**
     * 根据当前设备的 `productId` 或 `deviceName` 从白名单目录解析模型配置。
     */
    fun resolveWhitelistConfig(): WhitelistDeviceConfig? {
        val snapshot = stateRef.get()
        return catalog?.resolve(snapshot.productId, snapshot.deviceName)
    }

    override fun close() {
        closeWithReason(null)
    }

    private fun readLoop() {
        val readBuf = ByteArray(2048)
        var exitReason: Throwable? = null
        try {
            while (!closed.get()) {
                val readCount = transport.read(readBuf, 0, readBuf.size)
                if (readCount < 0) {
                    break
                }
                if (readCount == 0) continue

                val packets = frameDecoder.feed(readBuf, 0, readCount)
                for (packet in packets) {
                    handleIncomingPacket(packet)
                }
            }
        } catch (t: Throwable) {
            if (!closed.get()) {
                exitReason = t
            }
        } finally {
            closeWithReason(exitReason)
        }
    }

    internal fun handleIncomingPacket(packet: OpoPacket) {
        if (packet.isResponse) {
            timeoutTracker.resolve(address, packet)
        }

        applyPacketToState(packet)

        if (packet.isResponse) {
            pendingCallbacks.remove(packet.requestKey)?.invoke(packet)
        }
        listener?.onPacketReceived(address, packet)
    }

    private fun applyPacketToState(packet: OpoPacket) {
        val cmd = packet.cmd and 0xFFFF
        var changedSnapshot: MelodyDeviceState? = null
        var notifyEvent: AsyncNotificationEvent? = null

        when (cmd) {
            (OpoCmd.QUERY_PROTOCOL_BITMAP or OpoPacket.RESPONSE_MASK) -> {
                val cmds = protocolRegistry.updateFromBitmap(address, packet.payload)
                if (cmds != null) {
                    changedSnapshot = updateState {
                        copy(supportedCommands = cmds, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.NEGOTIATE_MTU or OpoPacket.RESPONSE_MASK) -> {
                val negotiatedMtu = OpoProtocolCodec.parseMtuResponse(packet)
                if (negotiatedMtu != null) {
                    changedSnapshot = updateState {
                        copy(mtu = negotiatedMtu, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK) -> {
                val pidResult = OpoProtocolCodec.parseProductIdResponse(packet)
                if (pidResult != null) {
                    val modelConfig = catalog?.findByProductId(pidResult.productIdHex)
                    changedSnapshot = updateState {
                        copy(
                            productId = pidResult.productIdHex,
                            colorId = colorId ?: pidResult.derivedColorId,
                            deviceName = deviceName.ifBlank { modelConfig?.name.orEmpty() },
                            lastUpdatedAt = System.currentTimeMillis(),
                        )
                    }
                }
            }

            (OpoCmd.QUERY_COLOR_ID or OpoPacket.RESPONSE_MASK) -> {
                val color = OpoProtocolCodec.parseColorIdResponse(packet)
                if (color != null) {
                    changedSnapshot = updateState {
                        copy(colorId = color, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK),
            OpoCmd.FEATURE_SWITCH_NOTIFY,
            (OpoCmd.FEATURE_SWITCH_NOTIFY or OpoPacket.RESPONSE_MASK) -> {
                val parsed = OpoProtocolCodec.parseFeatureQueryResponse(packet)
                if (parsed != null && parsed.isNotEmpty()) {
                    changedSnapshot = updateState {
                        val merged = LinkedHashMap(featureSwitches).apply { putAll(parsed) }
                        copy(featureSwitches = merged, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_CODEC_LIST or OpoPacket.RESPONSE_MASK) -> {
                val codecMask = OpoProtocolCodec.parseCodecMaskResponse(packet)
                if (codecMask != null) {
                    changedSnapshot = updateState {
                        copy(supportedCodecMask = codecMask.rawMask, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_CURRENT_CODEC or OpoPacket.RESPONSE_MASK) -> {
                val codec = OpoProtocolCodec.parseCurrentCodecResponse(packet)
                if (codec != null) {
                    changedSnapshot = updateState {
                        copy(highAudioCodec = codec, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_MULTI_CONNECT_DEVICES or OpoPacket.RESPONSE_MASK) -> {
                val devices = OpoProtocolCodec.parseMultiConnectEntries(packet)
                if (devices != null) {
                    changedSnapshot = updateState {
                        copy(multiConnectDevices = devices, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK) -> {
                val priority = OpoProtocolCodec.parsePriorityDeviceResponse(packet)
                if (priority != null) {
                    changedSnapshot = updateState {
                        copy(priorityDevice = priority, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_FIRMWARE or OpoPacket.RESPONSE_MASK) -> {
                val versions = OpoProtocolCodec.parseFirmwareResponse(packet)
                if (versions != null) {
                    changedSnapshot = updateState {
                        copy(firmwareVersions = versions, lastUpdatedAt = System.currentTimeMillis())
                    }
                }
            }

            (OpoCmd.QUERY_NOTIFY_CAPABILITY or OpoPacket.RESPONSE_MASK) -> {
                val eventIds = OpoProtocolCodec.parseNotifyCapabilityResponse(packet)
                if (!eventIds.isNullOrEmpty()) {
                    sendCommand(
                        OpoCmd.REGISTER_MULTI_NOTIFY,
                        OpoProtocolCodec.buildNotifyRegister(eventIds, useMultiCmd = true).payload,
                        trackTimeout = true,
                    )
                }
            }

            OpoCmd.NOTIFY_EVENT,
            (OpoCmd.NOTIFY_EVENT or OpoPacket.RESPONSE_MASK),
            (OpoCmd.REGISTER_NOTIFY_ALT or OpoPacket.RESPONSE_MASK) -> {
                val event = OpoProtocolCodec.parseAsyncNotification(packet)
                if (event != null) {
                    notifyEvent = event
                    changedSnapshot = applyNotificationToState(event)
                }
            }
        }

        if (changedSnapshot != null) {
            listener?.onStateChanged(address, changedSnapshot)
        }
        if (notifyEvent != null) {
            listener?.onNotification(address, notifyEvent)
        }
    }

    private fun applyNotificationToState(event: AsyncNotificationEvent): MelodyDeviceState? =
        when (event) {
            is AsyncNotificationEvent.BatteryChanged -> updateState {
                copy(batteryEntries = event.entries, lastUpdatedAt = System.currentTimeMillis())
            }
            is AsyncNotificationEvent.WearChanged -> updateState {
                copy(wearEntries = event.entries, lastUpdatedAt = System.currentTimeMillis())
            }
            is AsyncNotificationEvent.MultiConnectChanged -> updateState {
                copy(multiConnectDevices = event.entries, lastUpdatedAt = System.currentTimeMillis())
            }
            is AsyncNotificationEvent.PublicEvent -> {
                val priority = event.priorityDevice
                if (priority != null) {
                    updateState {
                        copy(priorityDevice = priority, lastUpdatedAt = System.currentTimeMillis())
                    }
                } else {
                    null
                }
            }
            else -> null
        }

    private inline fun updateState(transform: MelodyDeviceState.() -> MelodyDeviceState): MelodyDeviceState {
        synchronized(stateLock) {
            val updated = stateRef.get().transform()
            stateRef.set(updated)
            return updated
        }
    }

    private fun closeWithReason(reason: Throwable?) {
        if (!closed.compareAndSet(false, true)) return

        runCatching { transport.close() }
        frameDecoder.reset()
        timeoutTracker.clear(address)
        protocolRegistry.clear(address)
        packetFactory.reset(address)

        val timeoutPayload = byteArrayOf(TimeoutTracker.STATUS_TIMEOUT)
        val callbacks = pendingCallbacks.entries.toList()
        pendingCallbacks.clear()
        for ((reqKey, cb) in callbacks) {
            val baseCmd = reqKey and OpoPacket.BASE_CMD_MASK
            val seq = (reqKey ushr 16) and 0xFF
            runCatching {
                cb.invoke(
                    OpoPacket(
                        cmd = baseCmd or OpoPacket.RESPONSE_MASK,
                        seq = seq,
                        payload = timeoutPayload,
                    ),
                )
            }
        }

        txExecutor.shutdownNow()
        runCatching { txExecutor.awaitTermination(200, TimeUnit.MILLISECONDS) }

        val disconnectedSnapshot = updateState {
            copy(connected = false, lastUpdatedAt = System.currentTimeMillis())
        }
        listener?.onStateChanged(address, disconnectedSnapshot)
        listener?.onDisconnected(address, reason)
    }
}
