package moe.chenxy.melody.core.session

import android.content.Context
import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.protocol.AsyncNotificationEvent
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.protocol.OpoPacketFactory
import moe.chenxy.melody.core.protocol.ProtocolRegistry
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 多设备并发会话管理器（按 MAC 严格隔离）。
 *
 * 为每台连接设备维护独立 [MelodySession]（独立收发线程、帧解码器、序号计数、协议位图与不可变状态快照），
 * 确保双设备或多设备同时连接时互不抢占、状态互不覆盖。
 */
class MelodySessionManager(
    val catalog: WhitelistCatalog? = null,
    val packetFactory: OpoPacketFactory = OpoPacketFactory(),
    val protocolRegistry: ProtocolRegistry = ProtocolRegistry(),
    val timeoutTracker: TimeoutTracker = TimeoutTracker(),
    private val transportFactory: MelodyTransportFactory? = null,
    private val requestTimeoutMs: Long = TimeoutTracker.DEFAULT_TIMEOUT_MS,
) : Closeable {

    private val sessions = ConcurrentHashMap<String, MelodySession>()
    private val listeners = CopyOnWriteArraySet<MelodySessionListener>()

    private val fanoutListener = object : MelodySessionListener {
        override fun onConnected(address: String, state: MelodyDeviceState) {
            listeners.forEach { it.onConnected(address, state) }
        }

        override fun onDisconnected(address: String, reason: Throwable?) {
            // 仅当当前 sessions 映射仍指向该已断开实例时移除（防止替换会话时误删新会话）
            val current = sessions[address]
            if (current != null && !current.isConnected) {
                sessions.remove(address, current)
            }
            listeners.forEach { it.onDisconnected(address, reason) }
        }

        override fun onStateChanged(address: String, state: MelodyDeviceState) {
            listeners.forEach { it.onStateChanged(address, state) }
        }

        override fun onPacketReceived(address: String, packet: OpoPacket) {
            listeners.forEach { it.onPacketReceived(address, packet) }
        }

        override fun onNotification(address: String, event: AsyncNotificationEvent) {
            listeners.forEach { it.onNotification(address, event) }
        }
    }

    /** 注册全局多设备会话监听器。 */
    fun addListener(listener: MelodySessionListener) {
        listeners.add(listener)
    }

    /** 注销全局多设备会话监听器。 */
    fun removeListener(listener: MelodySessionListener) {
        listeners.remove(listener)
    }

    /**
     * 使用 Android 标准 RFCOMM SPP 建立并启动指定设备的独立会话。
     */
    @Throws(IOException::class)
    fun connectRfcomm(
        context: Context,
        address: String,
        deviceName: String = "",
        autoHandshake: Boolean = true,
    ): MelodySession {
        val normalized = MacAddressKey.normalize(address)
        val modelUuid = catalog?.findByName(deviceName)?.uuid
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val extraUuids = if (modelUuid != null) listOf(modelUuid) else emptyList()
        return connect(
            address = normalized,
            deviceName = deviceName,
            customTransportFactory = { mac -> RfcommMelodyTransport(context.applicationContext, mac, extraUuids) },
            autoHandshake = autoHandshake,
        )
    }

    /**
     * 建立并启动指定 MAC 的独立会话。若同一 MAC 已有旧会话，会先安全关闭旧会话再建立新会话。
     */
    @Throws(IOException::class)
    fun connect(
        address: String,
        deviceName: String = "",
        customTransportFactory: MelodyTransportFactory? = null,
        autoHandshake: Boolean = true,
    ): MelodySession {
        val normalized = MacAddressKey.normalize(address)
        val factory = customTransportFactory ?: transportFactory
            ?: throw IllegalStateException("未提供 MelodyTransportFactory，无法创建传输通道")

        val transport = factory.create(normalized)
        val newSession = MelodySession(
            rawAddress = normalized,
            initialDeviceName = deviceName,
            transport = transport,
            packetFactory = packetFactory,
            protocolRegistry = protocolRegistry,
            timeoutTracker = timeoutTracker,
            catalog = catalog,
            listener = fanoutListener,
            requestTimeoutMs = requestTimeoutMs,
        )

        val previous = sessions.put(normalized, newSession)
        previous?.close()

        try {
            newSession.start(sendHandshake = autoHandshake)
            return newSession
        } catch (t: Throwable) {
            sessions.remove(normalized, newSession)
            newSession.close()
            throw t
        }
    }

    /**
     * 断开并清理指定 MAC 的会话（不会影响其它任何已连接设备）。
     */
    fun disconnect(address: String) {
        val normalized = MacAddressKey.normalizeOrNull(address) ?: return
        val session = sessions.remove(normalized) ?: return
        session.close()
    }

    /**
     * 断开所有设备会话。
     */
    fun disconnectAll() {
        val snapshot = sessions.keys.toList()
        for (mac in snapshot) {
            disconnect(mac)
        }
    }

    /** 获取指定 MAC 的活动会话。 */
    fun getSession(address: String): MelodySession? {
        val normalized = MacAddressKey.normalizeOrNull(address) ?: return null
        return sessions[normalized]
    }

    /** 获取指定 MAC 的当前不可变状态快照。 */
    fun getDeviceState(address: String): MelodyDeviceState? =
        getSession(address)?.state

    /** 获取当前全部已连接设备的状态快照映射（Key 为规范化 MAC）。 */
    fun allDeviceStates(): Map<String, MelodyDeviceState> =
        sessions.entries.associate { (mac, session) -> mac to session.state }

    /** 向指定 MAC 设备发送命令。 */
    fun sendCommand(
        address: String,
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        trackTimeout: Boolean = true,
        onResponse: ((OpoPacket) -> Unit)? = null,
    ): OpoPacket? {
        val session = getSession(address) ?: return null
        return session.sendCommand(
            cmd = cmd,
            payload = payload,
            trackTimeout = trackTimeout,
            onResponse = onResponse,
        )
    }

    /** 向指定 MAC 设备发送异步命令并返回 Future。 */
    fun sendCommandAsync(
        address: String,
        cmd: Int,
        payload: ByteArray = ByteArray(0),
    ): CompletableFuture<OpoPacket>? =
        getSession(address)?.sendCommandAsync(cmd = cmd, payload = payload)

    /** 判断指定 MAC 设备是否支持某协议命令。 */
    fun isCommandSupported(address: String, cmd: Int): Boolean =
        protocolRegistry.isCommandSupported(address, cmd)

    override fun close() {
        disconnectAll()
        timeoutTracker.shutdown()
        listeners.clear()
    }
}
