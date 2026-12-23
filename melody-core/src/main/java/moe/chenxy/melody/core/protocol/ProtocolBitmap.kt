package moe.chenxy.melody.core.protocol

import moe.chenxy.melody.core.session.MacAddressKey
import java.util.concurrent.ConcurrentHashMap

/**
 * 协议能力位图（命令 `0x0100` / `0x8100`）定义与按 MAC 隔离的能力注册表。
 *
 * 完整映射源自官方 `com.oplus.melody.btsdk` (`i8/C1304a.java` / `Li8/a`)。
 */
object ProtocolBitmap {

    /** 11 个基础必选命令，所有支持 OPOv1 的设备默认全部支持。 */
    val BASE_ALWAYS_SUPPORTED: Set<Int> = setOf(
        0x0100,
        0x0101,
        0x0102,
        0x0103,
        0x0104,
        0x0106,
        0x010B,
        0x010D,
        0x0F00,
        0x0F03,
        0x0F04,
    )

    /** 69 个能力位图槽位（bit 0..68）到对应协议命令码的映射表。 */
    val BIT_TO_COMMANDS: List<IntArray> = listOf(
        /* bit 00 */ intArrayOf(0x0105),
        /* bit 01 */ intArrayOf(0x0106),
        /* bit 02 */ intArrayOf(0x0107),
        /* bit 03 */ intArrayOf(0x0108, 0x0401, 0x0416),
        /* bit 04 */ intArrayOf(0x0109),
        /* bit 05 */ intArrayOf(0x0400),
        /* bit 06 */ intArrayOf(0x0402),
        /* bit 07 */ intArrayOf(0x0403),
        /* bit 08 */ intArrayOf(0x010C, 0x0404),
        /* bit 09 */ intArrayOf(0x0405),
        /* bit 10 */ intArrayOf(0x0406, 0x010F),
        /* bit 11 */ intArrayOf(0x0407),
        /* bit 12 */ intArrayOf(),
        /* bit 13 */ intArrayOf(0x0408),
        /* bit 14 */ intArrayOf(0x0409),
        /* bit 15 */ intArrayOf(),
        /* bit 16 */ intArrayOf(),
        /* bit 17 */ intArrayOf(0x0114),
        /* bit 18 */ intArrayOf(),
        /* bit 19 */ intArrayOf(0x040E, 0x040D, 0x0115, 0x0116),
        /* bit 20 */ intArrayOf(0x040F),
        /* bit 21 */ intArrayOf(0x0410, 0x0119),
        /* bit 22 */ intArrayOf(0x0205),
        /* bit 23 */ intArrayOf(0x0F00),
        /* bit 24 */ intArrayOf(),
        /* bit 25 */ intArrayOf(0x0118, 0x0411),
        /* bit 26 */ intArrayOf(0x011A, 0x0412),
        /* bit 27 */ intArrayOf(0x011C, 0x0413),
        /* bit 28 */ intArrayOf(),
        /* bit 29 */ intArrayOf(0x0112, 0x040B),
        /* bit 30 */ intArrayOf(0x011E, 0x011F, 0x0415),
        /* bit 31 */ intArrayOf(0x040D),
        /* bit 32 */ intArrayOf(),
        /* bit 33 */ intArrayOf(0x0121, 0x0417),
        /* bit 34 */ intArrayOf(0x0122, 0x0418),
        /* bit 35 */ intArrayOf(0x0419),
        /* bit 36 */ intArrayOf(0x011D, 0x0414),
        /* bit 37 */ intArrayOf(0x0123, 0x041A),
        /* bit 38 */ intArrayOf(0x0124, 0x041B),
        /* bit 39 */ intArrayOf(0x0125, 0x041C, 0x0127, 0x041D, 0x041F),
        /* bit 40 */ intArrayOf(0x0421, 0x0023, 0x0024, 0x0022, 0x0126, 0x0129),
        /* bit 41 */ intArrayOf(0xEF01),
        /* bit 42 */ intArrayOf(0xEF02),
        /* bit 43 */ intArrayOf(0xEF03, 0x041E),
        /* bit 44 */ intArrayOf(0x0420),
        /* bit 45 */ intArrayOf(0x001C),
        /* bit 46 */ intArrayOf(),
        /* bit 47 */ intArrayOf(0x0422, 0x012A),
        /* bit 48 */ intArrayOf(0xEF04),
        /* bit 49 */ intArrayOf(0x0423, 0x012B),
        /* bit 50 */ intArrayOf(),
        /* bit 51 */ intArrayOf(0x0424),
        /* bit 52 */ intArrayOf(0xEF06),
        /* bit 53 */ intArrayOf(),
        /* bit 54 */ intArrayOf(),
        /* bit 55 */ intArrayOf(0x0425, 0x012E, 0x0426),
        /* bit 56 */ intArrayOf(0x012F),
        /* bit 57 */ intArrayOf(0x0427, 0x0130),
        /* bit 58 */ intArrayOf(0x0131, 0x0428),
        /* bit 59 */ intArrayOf(0x0429, 0x0132),
        /* bit 60 */ intArrayOf(0x0014),
        /* bit 61 */ intArrayOf(0x042D, 0x0133),
        /* bit 62 */ intArrayOf(0x042E),
        /* bit 63 */ intArrayOf(0xEF07),
        /* bit 64 */ intArrayOf(0xEF08, 0x0136, 0x0433),
        /* bit 65 */ intArrayOf(0xEF09),
        /* bit 66 */ intArrayOf(0x0431, 0x0134),
        /* bit 67 */ intArrayOf(0x0432, 0x0135, 0x0435),
        /* bit 68 */ intArrayOf(0x0117),
    )

    /**
     * 解码 `0x8100` 能力位图响应的 payload（格式 `[status(1B), bitmap...]`，LSB-first）。
     *
     * @param payload `0x8100` 响应载荷
     * @return 解析出的完整命令支持集合（已包含 [BASE_ALWAYS_SUPPORTED]）；若状态非 0 或长度不足返回 `null`
     */
    fun decodeResponsePayload(payload: ByteArray): Set<Int>? {
        if (payload.size < 2) return null
        val status = payload[0].toInt() and 0xFF
        if (status != 0) return null
        return decodeBitmapBytes(payload, startOffset = 1)
    }

    /**
     * 从位图字节切片（不含 status 前缀）展开支持命令集合，合并 [BASE_ALWAYS_SUPPORTED]。
     *
     * 按 LSB-first 规则检查：`bytes[startOffset + bit / 8] and (1 shl (bit % 8)) != 0`。
     */
    fun decodeBitmapBytes(bytes: ByteArray, startOffset: Int = 0): Set<Int> {
        val result = LinkedHashSet<Int>(BASE_ALWAYS_SUPPORTED.size + 32)
        result.addAll(BASE_ALWAYS_SUPPORTED)
        if (startOffset >= bytes.size) return result

        val bitmapByteLen = bytes.size - startOffset
        val maxBits = minOf(BIT_TO_COMMANDS.size, bitmapByteLen * 8)
        for (bit in 0 until maxBits) {
            val byteIndex = startOffset + (bit ushr 3)
            val bitMask = 1 shl (bit and 0x07)
            if ((bytes[byteIndex].toInt() and bitMask) != 0) {
                for (cmd in BIT_TO_COMMANDS[bit]) {
                    result.add(cmd)
                }
            }
        }
        return result
    }
}

/**
 * 按 MAC 严格隔离的设备协议能力注册表。
 */
class ProtocolRegistry {

    private val registry = ConcurrentHashMap<String, Set<Int>>()

    /**
     * 使用收到的 `0x8100` 响应 payload 更新指定 MAC 的支持命令集合。
     *
     * @return 更新后的命令集合；若 payload 无效或 status 非 0 则返回 `null`（不覆盖已有记录）
     */
    fun updateFromBitmap(mac: String, payload: ByteArray): Set<Int>? {
        val decoded = ProtocolBitmap.decodeResponsePayload(payload) ?: return null
        val key = MacAddressKey.normalize(mac)
        val snapshot = decoded.toSet()
        registry[key] = snapshot
        return snapshot
    }

    /**
     * 查询指定 MAC 是否支持目标命令（自动去除 `0x8000` 响应位）。
     * 若尚未上报位图，仅对 [ProtocolBitmap.BASE_ALWAYS_SUPPORTED] 返回 `true`。
     */
    fun isCommandSupported(mac: String, cmd: Int): Boolean {
        val baseCmd = cmd and OpoPacket.BASE_CMD_MASK
        val key = MacAddressKey.normalizeOrNull(mac)
        val supported = if (key != null) registry[key] else null
        return if (supported != null) {
            baseCmd in supported
        } else {
            baseCmd in ProtocolBitmap.BASE_ALWAYS_SUPPORTED
        }
    }

    /**
     * 获取指定 MAC 当前已知的支持命令集合；尚未查询过位图时返回 [ProtocolBitmap.BASE_ALWAYS_SUPPORTED]。
     */
    fun supportedCommands(mac: String): Set<Int> {
        val key = MacAddressKey.normalizeOrNull(mac) ?: return ProtocolBitmap.BASE_ALWAYS_SUPPORTED
        return registry[key] ?: ProtocolBitmap.BASE_ALWAYS_SUPPORTED
    }

    /**
     * 清除指定 MAC 的能力缓存（设备断开或销毁会话时调用）。
     */
    fun clear(mac: String) {
        val key = MacAddressKey.normalizeOrNull(mac) ?: return
        registry.remove(key)
    }

    /**
     * 清空所有设备的能力缓存。
     */
    fun clearAll() {
        registry.clear()
    }
}
