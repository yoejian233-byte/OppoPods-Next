package moe.chenxy.melody.core.protocol

import moe.chenxy.melody.core.session.MacAddressKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * OPOv1 数据包构造工厂。
 *
 * 按规范化 MAC 地址维护独立的 `0..255` 自增序列号 `seq`，确保多耳机并发连接时序号严格隔离。
 */
class OpoPacketFactory {

    private val seqCounters = ConcurrentHashMap<String, AtomicInteger>()

    /**
     * 为指定 MAC 分配下一个 `0..255` 序列号。
     */
    fun nextSeq(mac: String): Int {
        val key = MacAddressKey.normalize(mac)
        val counter = seqCounters.computeIfAbsent(key) { AtomicInteger(0) }
        return counter.getAndIncrement() and 0xFF
    }

    /**
     * 构造指定 MAC 的新请求/通知包，自动分配独立自增 `seq`。
     */
    fun create(mac: String, cmd: Int, payload: ByteArray = ByteArray(0)): OpoPacket {
        val seq = nextSeq(mac)
        return OpoPacket(cmd = cmd and 0xFFFF, seq = seq, payload = payload)
    }

    /**
     * 使用显式 `seq` 构造数据包（如固件回包测试、特定 seq 响应等场景）。
     */
    fun createWithSeq(cmd: Int, seq: Int, payload: ByteArray = ByteArray(0)): OpoPacket =
        OpoPacket(cmd = cmd and 0xFFFF, seq = seq and 0xFF, payload = payload)

    /**
     * 重置指定 MAC 的序列号计数器（设备断开或重建会话时调用）。
     */
    fun reset(mac: String) {
        val key = MacAddressKey.normalizeOrNull(mac) ?: return
        seqCounters.remove(key)
    }

    /**
     * 清空所有设备的序列号计数器。
     */
    fun clear() {
        seqCounters.clear()
    }
}
