package moe.chenxy.melody.core.session

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 底层字节收发传输抽象（支持标准 Android RFCOMM SPP 与测试用内存 Fake 传输）。
 */
interface MelodyTransport : Closeable {
    /** 传输通道当前是否已打开连接。 */
    val isOpen: Boolean

    /** 建立连接；连接失败应抛出 [IOException]。 */
    @Throws(IOException::class)
    fun connect()

    /** 从通道阻塞读取最多 [length] 字节到 [buffer]，返回实际读取字节数（`-1` 表示 EOF）。 */
    @Throws(IOException::class)
    fun read(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size - offset): Int

    /** 向通道写入完整字节数组。 */
    @Throws(IOException::class)
    fun write(bytes: ByteArray)

    /** 幂等关闭通道，唤醒阻塞中的 [read]。 */
    override fun close()
}

/** 传输通道工厂接口。 */
fun interface MelodyTransportFactory {
    fun create(deviceAddress: String): MelodyTransport
}

/**
 * 基于标准 Android [BluetoothSocket] 的 RFCOMM SPP 传输实现（零 ColorOS 私有 API 依赖）。
 *
 * 按官方 UUID 优先级依次尝试连接：
 * 1. `00001107-D102-11E1-9B23-00025B00A5A5`
 * 2. `0000079A-D102-11E1-9B23-00025B00A5A5`
 * 3. `00001101-0000-1000-8000-00805F9B34FB`
 */
class RfcommMelodyTransport(
    private val context: Context,
    deviceAddress: String,
    extraPreferredUuids: List<UUID> = emptyList(),
) : MelodyTransport {

    val address: String = MacAddressKey.normalize(deviceAddress)
    private val candidateUuids: List<UUID> = buildList {
        extraPreferredUuids.forEach { if (it !in this) add(it) }
        DEFAULT_SPP_UUIDS.forEach { if (it !in this) add(it) }
    }

    private val openFlag = AtomicBoolean(false)
    private val writeLock = Any()

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var inputStream: InputStream? = null

    @Volatile
    private var outputStream: OutputStream? = null

    override val isOpen: Boolean
        get() = openFlag.get() && socket?.isConnected == true

    @SuppressLint("MissingPermission")
    override fun connect() {
        if (isOpen) return
        val btManager = context.getSystemService(BluetoothManager::class.java)
            ?: throw IOException("系统 BluetoothManager 不可用")
        val adapter = btManager.adapter
            ?: throw IOException("本机蓝牙适配器不可用")
        val remoteDevice = adapter.getRemoteDevice(address)

        var lastError: IOException? = null
        for (uuid in candidateUuids) {
            var candidateSocket: BluetoothSocket? = null
            try {
                candidateSocket = remoteDevice.createRfcommSocketToServiceRecord(uuid)
                candidateSocket.connect()
                socket = candidateSocket
                inputStream = candidateSocket.inputStream
                outputStream = candidateSocket.outputStream
                openFlag.set(true)
                return
            } catch (e: IOException) {
                lastError = e
                runCatching { candidateSocket?.close() }
            } catch (e: SecurityException) {
                runCatching { candidateSocket?.close() }
                throw IOException("缺少蓝牙连接权限 (BLUETOOTH_CONNECT)", e)
            }
        }
        throw lastError ?: IOException("无法通过任意已知 SPP UUID 连接设备 $address")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val stream = inputStream ?: throw IOException("RFCOMM 输入流尚未就绪")
        return stream.read(buffer, offset, length)
    }

    override fun write(bytes: ByteArray) {
        val stream = outputStream ?: throw IOException("RFCOMM 输出流尚未就绪")
        synchronized(writeLock) {
            stream.write(bytes)
            stream.flush()
        }
    }

    override fun close() {
        openFlag.set(false)
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
    }

    companion object {
        val UUID_OPO_PRIMARY: UUID = UUID.fromString("00001107-D102-11E1-9B23-00025B00A5A5")
        val UUID_OPO_SECONDARY: UUID = UUID.fromString("0000079A-D102-11E1-9B23-00025B00A5A5")
        val UUID_SPP_STANDARD: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        val DEFAULT_SPP_UUIDS: List<UUID> = listOf(
            UUID_OPO_PRIMARY,
            UUID_OPO_SECONDARY,
            UUID_SPP_STANDARD,
        )
    }
}
