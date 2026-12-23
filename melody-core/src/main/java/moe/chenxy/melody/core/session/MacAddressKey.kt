package moe.chenxy.melody.core.session

/**
 * 蓝牙 MAC 地址规范化与字节序转换工具。
 *
 * 约定统一采用大写冒号分隔格式（例如 `AA:BB:CC:DD:EE:FF`）作为多设备会话与注册表的隔离主键。
 */
object MacAddressKey {

    private const val ADDRESS_BYTES_LEN = 6

    /**
     * 将任意常见格式的 MAC 字符串（支持 `:`、`-` 或无分隔符，大小写混写）规范化为 `AA:BB:CC:DD:EE:FF`。
     *
     * @throws IllegalArgumentException 当输入无法解析为 6 字节十六进制 MAC 时抛出
     */
    fun normalize(address: String): String {
        val hex = extractHex(address)
            ?: throw IllegalArgumentException("无效的蓝牙 MAC 地址: '$address'")
        return buildString(17) {
            for (i in 0 until ADDRESS_BYTES_LEN) {
                if (i > 0) append(':')
                append(hex[i * 2])
                append(hex[i * 2 + 1])
            }
        }
    }

    /**
     * 尝试规范化 MAC 地址；非法输入返回 `null`。
     */
    fun normalizeOrNull(address: String?): String? {
        if (address.isNullOrBlank()) return null
        val hex = extractHex(address) ?: return null
        return buildString(17) {
            for (i in 0 until ADDRESS_BYTES_LEN) {
                if (i > 0) append(':')
                append(hex[i * 2])
                append(hex[i * 2 + 1])
            }
        }
    }

    /**
     * 将 MAC 地址转为大端序（显示顺序）6 字节数组，如 `AA:BB:CC:DD:EE:FF` -> `[0xAA, 0xBB, ..., 0xFF]`。
     */
    fun toBigEndianBytes(address: String): ByteArray {
        val hex = extractHex(address)
            ?: throw IllegalArgumentException("无效的蓝牙 MAC 地址: '$address'")
        return ByteArray(ADDRESS_BYTES_LEN) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    /**
     * 尝试将 MAC 地址转为大端序 6 字节数组；非法输入返回 `null`。
     */
    fun toBigEndianBytesOrNull(address: String?): ByteArray? {
        val hex = address?.let(::extractHex) ?: return null
        return ByteArray(ADDRESS_BYTES_LEN) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    /**
     * 将 MAC 地址转为小端反序 6 字节数组，如 `AA:BB:CC:DD:EE:FF` -> `[0xFF, 0xEE, ..., 0xAA]`。
     */
    fun toLittleEndianBytes(address: String): ByteArray = toBigEndianBytes(address).reversedArray()

    /**
     * 从大端序（显示顺序）6 字节还原规范化 MAC 字符串。
     */
    fun fromBigEndianBytes(bytes: ByteArray, offset: Int = 0): String {
        require(offset >= 0 && offset + ADDRESS_BYTES_LEN <= bytes.size) {
            "MAC 字节数组越界: offset=$offset, size=${bytes.size}"
        }
        return buildString(17) {
            for (i in 0 until ADDRESS_BYTES_LEN) {
                if (i > 0) append(':')
                val v = bytes[offset + i].toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }

    /**
     * 从小端反序（OPPO 协议部分多设备响应采用）6 字节还原规范化 MAC 字符串。
     */
    fun fromLittleEndianBytes(bytes: ByteArray, offset: Int = 0): String {
        require(offset >= 0 && offset + ADDRESS_BYTES_LEN <= bytes.size) {
            "MAC 字节数组越界: offset=$offset, size=${bytes.size}"
        }
        return buildString(17) {
            for (i in ADDRESS_BYTES_LEN - 1 downTo 0) {
                if (i < ADDRESS_BYTES_LEN - 1) append(':')
                val v = bytes[offset + i].toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }

    private fun extractHex(raw: String): String? {
        val trimmed = raw.trim()
        val sb = StringBuilder(12)
        for (ch in trimmed) {
            when (ch) {
                ':', '-', ' ' -> continue
                in '0'..'9' -> sb.append(ch)
                in 'a'..'f' -> sb.append(ch.uppercaseChar())
                in 'A'..'F' -> sb.append(ch)
                else -> return null
            }
        }
        return if (sb.length == 12) sb.toString() else null
    }

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
    )
}
