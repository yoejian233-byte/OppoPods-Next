package moe.chenxy.melody.core.protocol

/**
 * OPOv1 应用层数据包，5 字节小端包头：`cmd(2B) + seq(1B) + len(2B) + payload(len B)`。
 */
data class OpoPacket(
    val cmd: Int,
    val seq: Int,
    val payload: ByteArray = ByteArray(0),
) {
    /** 是否为响应包（cmd 最高位 bit15 为 1）。 */
    val isResponse: Boolean
        get() = (cmd and RESPONSE_MASK) != 0

    /** 去除响应标志位后的基础命令号（`cmd and 0x7FFF`）。 */
    val baseCmd: Int
        get() = cmd and BASE_CMD_MASK

    /** 请求与响应匹配的唯一键：`((seq and 0xFF) shl 16) or baseCmd`。 */
    val requestKey: Int
        get() = computeRequestKey(cmd, seq)

    /**
     * 序列化为内层 `OpoPacket` 字节数组（小端包头 + payload）。
     */
    fun toBytes(): ByteArray {
        val out = ByteArray(HEADER_SIZE + payload.size)
        out[0] = (cmd and 0xFF).toByte()
        out[1] = ((cmd ushr 8) and 0xFF).toByte()
        out[2] = (seq and 0xFF).toByte()
        out[3] = (payload.size and 0xFF).toByte()
        out[4] = ((payload.size ushr 8) and 0xFF).toByte()
        if (payload.isNotEmpty()) {
            payload.copyInto(out, HEADER_SIZE)
        }
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpoPacket) return false
        return (cmd and 0xFFFF) == (other.cmd and 0xFFFF) &&
            (seq and 0xFF) == (other.seq and 0xFF) &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = cmd and 0xFFFF
        result = 31 * result + (seq and 0xFF)
        result = 31 * result + payload.contentHashCode()
        return result
    }

    override fun toString(): String {
        val hexCmd = "0x%04X".format(cmd and 0xFFFF)
        val hexSeq = "0x%02X".format(seq and 0xFF)
        return "OpoPacket(cmd=$hexCmd, seq=$hexSeq, len=${payload.size})"
    }

    companion object {
        const val HEADER_SIZE = 5
        const val RESPONSE_MASK = 0x8000
        const val BASE_CMD_MASK = 0x7FFF

        /** 计算请求/响应匹配键，供超时跟踪器与会话收发使用。 */
        fun computeRequestKey(cmd: Int, seq: Int): Int =
            ((seq and 0xFF) shl 16) or (cmd and BASE_CMD_MASK)

        /**
         * 从内层 `OpoPacket` 字节数组反序列化；当实际字节不足 5 字节或小于 `HEADER_SIZE + payloadLen` 时返回 `null`，
         * 若末尾存在冗余填充字节则按 `payloadLen` 精确切片。
         */
        fun fromBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): OpoPacket? {
            if (offset < 0 || length < HEADER_SIZE || offset + length > bytes.size) return null
            val cmd = (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8)
            val seq = bytes[offset + 2].toInt() and 0xFF
            val payloadLen = (bytes[offset + 3].toInt() and 0xFF) or
                ((bytes[offset + 4].toInt() and 0xFF) shl 8)
            if (length < HEADER_SIZE + payloadLen) return null
            val payload = if (payloadLen == 0) {
                ByteArray(0)
            } else {
                bytes.copyOfRange(offset + HEADER_SIZE, offset + HEADER_SIZE + payloadLen)
            }
            return OpoPacket(cmd = cmd, seq = seq, payload = payload)
        }
    }
}
