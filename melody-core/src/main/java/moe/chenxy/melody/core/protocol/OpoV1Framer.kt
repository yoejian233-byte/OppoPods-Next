package moe.chenxy.melody.core.protocol

import java.io.ByteArrayOutputStream

/**
 * OPOv1 链路层帧编解码器，对应官方 `OPOv1Wrapper` + `TLVDataProcessor`。
 *
 * 帧格式：
 * `0xAA | LEB128(bodyLen) | controlByte | 0x00 | [FSN(1B, 仅分片)] | data...`
 *
 * - `controlByte`: `0` = 单包，`1` = 分片首片，`2` = 分片中间片，`3` = 分片末片。
 * - `LEB128`: 每字节低 7 位有效，最高位 `0x80` 置位表示后续仍有长度字节（`<= 127` 占 1B，`>= 128` 占 2B+）。
 */
object OpoV1Framer {

    const val FRAME_HEADER: Byte = 0xAA.toByte()
    const val DEFAULT_MTU = 512
    const val MIN_MTU = 16
    const val MAX_FRAME_BODY_LENGTH = 16_383
    const val MAX_MESSAGE_SIZE = 65_535

    const val CONTROL_SINGLE = 0
    const val CONTROL_FIRST = 1
    const val CONTROL_MIDDLE = 2
    const val CONTROL_LAST = 3

    /**
     * 将 [OpoPacket] 按指定 [mtu] 编码为一个或多个可直接写入 RFCOMM 的链路层帧。
     */
    fun encode(packet: OpoPacket, mtu: Int = DEFAULT_MTU): List<ByteArray> =
        encode(packet.toBytes(), mtu)

    /**
     * 将内层 `OpoPacket` 字节序列按指定 [mtu] 编码为单帧或多片分片帧列表。
     */
    fun encode(packetBytes: ByteArray, mtu: Int = DEFAULT_MTU): List<ByteArray> {
        val safeMtu = mtu.coerceAtLeast(MIN_MTU)
        val singleBodyLen = 2 + packetBytes.size
        val singleTotalLen = 1 + leb128Size(singleBodyLen) + singleBodyLen
        if (singleTotalLen <= safeMtu) {
            return listOf(buildFrame(control = CONTROL_SINGLE, fsn = null, data = packetBytes, offset = 0, length = packetBytes.size))
        }

        val maxChunkSize = computeMaxFragmentChunkSize(safeMtu)
        if (packetBytes.isEmpty()) {
            return listOf(buildFrame(control = CONTROL_SINGLE, fsn = null, data = packetBytes, offset = 0, length = 0))
        }

        val totalChunks = (packetBytes.size + maxChunkSize - 1) / maxChunkSize
        val frames = ArrayList<ByteArray>(totalChunks)
        var offset = 0
        var fsn = 0
        while (offset < packetBytes.size) {
            val remaining = packetBytes.size - offset
            val chunkLen = minOf(maxChunkSize, remaining)
            val isFirst = offset == 0
            val isLast = offset + chunkLen >= packetBytes.size
            val control = when {
                isFirst -> CONTROL_FIRST
                isLast -> CONTROL_LAST
                else -> CONTROL_MIDDLE
            }
            frames.add(buildFrame(control = control, fsn = fsn and 0xFF, data = packetBytes, offset = offset, length = chunkLen))
            offset += chunkLen
            fsn++
        }
        return frames
    }

    private fun computeMaxFragmentChunkSize(mtu: Int): Int {
        // 分片开销：0xAA(1B) + LEB128(3 + chunkLen) + control(1B) + 0x00(1B) + FSN(1B)
        var chunk = (mtu - 5).coerceAtLeast(1)
        while (chunk > 1 && 1 + leb128Size(3 + chunk) + 3 + chunk > mtu) {
            chunk--
        }
        return chunk.coerceAtLeast(1)
    }

    private fun buildFrame(
        control: Int,
        fsn: Int?,
        data: ByteArray,
        offset: Int,
        length: Int,
    ): ByteArray {
        val headerFieldsLen = if (fsn != null) 3 else 2
        val bodyLen = headerFieldsLen + length
        val lebBytes = encodeLeb128(bodyLen)
        val out = ByteArray(1 + lebBytes.size + bodyLen)
        var pos = 0
        out[pos++] = FRAME_HEADER
        lebBytes.copyInto(out, pos)
        pos += lebBytes.size
        out[pos++] = (control and 0x03).toByte()
        out[pos++] = 0x00
        if (fsn != null) {
            out[pos++] = (fsn and 0xFF).toByte()
        }
        if (length > 0) {
            data.copyInto(out, pos, offset, offset + length)
        }
        return out
    }

    /** 计算无符号整数的 LEB128 编码长度（字节数）。 */
    fun leb128Size(value: Int): Int {
        var v = value
        var count = 0
        do {
            count++
            v = v ushr 7
        } while (v != 0)
        return count
    }

    /** 将非负整数编码为 LEB128 字节数组。 */
    fun encodeLeb128(value: Int): ByteArray {
        require(value >= 0) { "LEB128 长度不能为负: $value" }
        val size = leb128Size(value)
        val result = ByteArray(size)
        var v = value
        for (i in 0 until size) {
            val low7 = v and 0x7F
            v = v ushr 7
            result[i] = (if (v != 0) (low7 or 0x80) else low7).toByte()
        }
        return result
    }
}

/**
 * OPOv1 流式帧解码器（非线程安全，每台设备会话应持有独立实例）。
 *
 * 支持：
 * 1. 跨 MTU 拆包/半包流式喂入；
 * 2. 单次读取包含多帧的粘包拆解；
 * 3. 遇到脏数据或长度越界时自动扫描下一个 `0xAA` 重同步；
 * 4. 多片 FSN 顺序校验与完整 `OpoPacket` 重组。
 */
class OpoV1FrameDecoder {

    private var pending = ByteArray(0)
    private val fragmentStream = ByteArrayOutputStream()
    private var inFragment = false
    private var expectedFsn = 0

    /**
     * 喂入新收到的字节片段，返回本次已完整解析（并完成多片重组）的 [OpoPacket] 列表。
     */
    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): List<OpoPacket> {
        if (length <= 0) return emptyList()
        require(offset >= 0 && offset + length <= bytes.size) {
            "feed 参数越界: offset=$offset, length=$length, size=${bytes.size}"
        }

        val combined = ByteArray(pending.size + length)
        if (pending.isNotEmpty()) {
            pending.copyInto(combined, 0)
        }
        bytes.copyInto(combined, pending.size, offset, offset + length)

        val packets = mutableListOf<OpoPacket>()
        var cursor = 0
        while (cursor < combined.size) {
            if (combined[cursor] != OpoV1Framer.FRAME_HEADER) {
                cursor++
                continue
            }

            val available = combined.size - cursor
            if (available < 2) {
                break // 等待 LEB128 字节
            }

            // 尝试解析 LEB128 长度字段（最多 3 字节）
            var lebBytes = 0
            var bodyLength = 0
            var shift = 0
            var needMoreBytes = false
            var invalidLeb = false

            while (true) {
                if (1 + lebBytes >= available) {
                    needMoreBytes = true
                    break
                }
                val b = combined[cursor + 1 + lebBytes].toInt() and 0xFF
                lebBytes++
                bodyLength = bodyLength or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) {
                    break
                }
                shift += 7
                if (lebBytes >= 3) {
                    invalidLeb = true
                    break
                }
            }

            if (invalidLeb || (!needMoreBytes && (bodyLength < 2 || bodyLength > OpoV1Framer.MAX_FRAME_BODY_LENGTH))) {
                // 伪帧头或非法长度，跳过当前 0xAA 向后重同步
                cursor++
                continue
            }

            if (needMoreBytes) {
                break
            }

            val bodyStart = cursor + 1 + lebBytes
            val frameEnd = bodyStart + bodyLength
            if (frameEnd > combined.size) {
                break // 半包，保留等待下次 feed
            }

            handleFrameBody(combined, bodyStart, bodyLength)?.let(packets::add)
            cursor = frameEnd
        }

        pending = if (cursor < combined.size) {
            combined.copyOfRange(cursor, combined.size)
        } else {
            ByteArray(0)
        }
        return packets
    }

    /**
     * 清空未解析缓冲与分片重组状态。
     */
    fun reset() {
        pending = ByteArray(0)
        clearFragments()
    }

    private fun handleFrameBody(buffer: ByteArray, bodyStart: Int, bodyLength: Int): OpoPacket? {
        val control = buffer[bodyStart].toInt() and 0x03
        if (control == OpoV1Framer.CONTROL_SINGLE) {
            clearFragments()
            return OpoPacket.fromBytes(buffer, bodyStart + 2, bodyLength - 2)
        }

        // 分片帧至少包含 control(1B) + reserved(1B) + fsn(1B)
        if (bodyLength < 3) {
            clearFragments()
            return null
        }

        val fsn = buffer[bodyStart + 2].toInt() and 0xFF
        val chunkOffset = bodyStart + 3
        val chunkLength = bodyLength - 3

        if (control == OpoV1Framer.CONTROL_FIRST) {
            clearFragments()
            if (fsn != 0) {
                return null
            }
            if (chunkLength > OpoV1Framer.MAX_MESSAGE_SIZE) {
                return null
            }
            inFragment = true
            fragmentStream.write(buffer, chunkOffset, chunkLength)
            expectedFsn = 1
            return null
        }

        if (!inFragment || fsn != expectedFsn) {
            clearFragments()
            return null
        }

        if (fragmentStream.size() + chunkLength > OpoV1Framer.MAX_MESSAGE_SIZE) {
            clearFragments()
            return null
        }

        fragmentStream.write(buffer, chunkOffset, chunkLength)
        expectedFsn = (fsn + 1) and 0xFF

        if (control != OpoV1Framer.CONTROL_LAST) {
            return null
        }

        val assembled = fragmentStream.toByteArray()
        clearFragments()
        return OpoPacket.fromBytes(assembled)
    }

    private fun clearFragments() {
        inFragment = false
        expectedFsn = 0
        fragmentStream.reset()
    }
}
