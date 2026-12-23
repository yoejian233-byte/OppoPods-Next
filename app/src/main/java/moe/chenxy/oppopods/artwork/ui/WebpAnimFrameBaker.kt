package moe.chenxy.oppopods.artwork.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import moe.chenxy.oppopods.artwork.isArtworkWebp
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * 解析 WebP 容器（动态与静态单帧）并烘焙为原生弹窗可用的逐帧 WebP ZIP 归档。
 */
internal object WebpAnimFrameBaker {
    internal const val MAX_BAKED_FRAMES = 72
    private const val MIN_INTERVAL_MS = 16
    private const val MAX_INTERVAL_MS = 120
    private const val MAX_CANVAS_DIM = 4096
    private const val WEBP_QUALITY = 90

    internal const val VP8X_FLAG_ANIMATION = 0x02
    internal const val VP8X_FLAG_ALPHA = 0x10

    private const val CHUNK_VP8X = "VP8X"
    private const val CHUNK_ANIM = "ANIM"
    private const val CHUNK_ANMF = "ANMF"
    private const val CHUNK_ALPH = "ALPH"
    internal const val CHUNK_VP8 = "VP8 "
    internal const val CHUNK_VP8L = "VP8L"

    /** 解析出的单个 ANMF 动画帧块 */
    internal data class WebpFrameChunk(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val durationMs: Int,
        val disposeToBackground: Boolean,
        /** true 对应 WebP flag bit1=0（SRC_OVER 透明混合）；false 对应 bit1=1（SRC 覆盖） */
        val blendWithPrevious: Boolean,
        val alphaChunkPayload: ByteArray?,
        val imageChunkFourCc: String,
        val imageChunkPayload: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is WebpFrameChunk) return false
            return x == other.x &&
                y == other.y &&
                width == other.width &&
                height == other.height &&
                durationMs == other.durationMs &&
                disposeToBackground == other.disposeToBackground &&
                blendWithPrevious == other.blendWithPrevious &&
                alphaChunkPayload.contentEquals(other.alphaChunkPayload) &&
                imageChunkFourCc == other.imageChunkFourCc &&
                imageChunkPayload.contentEquals(other.imageChunkPayload)
        }

        override fun hashCode(): Int {
            var result = x
            result = 31 * result + y
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + durationMs
            result = 31 * result + disposeToBackground.hashCode()
            result = 31 * result + blendWithPrevious.hashCode()
            result = 31 * result + (alphaChunkPayload?.contentHashCode() ?: 0)
            result = 31 * result + imageChunkFourCc.hashCode()
            result = 31 * result + imageChunkPayload.contentHashCode()
            return result
        }
    }

    /** 解析后的 RIFF WebP 容器元数据与帧列表 */
    internal data class ParsedWebpContainer(
        val canvasWidth: Int,
        val canvasHeight: Int,
        val isAnimated: Boolean,
        val hasAlpha: Boolean,
        val backgroundColor: Int,
        val loopCount: Int,
        val frames: List<WebpFrameChunk>,
        val rawBytes: ByteArray,
    )

    /** 时间轴重采样方案 */
    internal data class FrameSamplePlan(
        val intervalMs: Int,
        val sampleFrameIndices: List<Int>,
    )

    /** 图形画布操作抽象，便于真机 Android 渲染与 JVM 单元测试复用同一两段式烘焙状态机 */
    internal interface CanvasHandle<Img> {
        val snapshot: Img
        fun clearRect(left: Float, top: Float, right: Float, bottom: Float)
        fun drawFrame(
            frame: Img,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            blendWithPrevious: Boolean,
        )
        fun release()
    }

    /** 图形解码、缩放、WebP 编码与第二幕合成后端 */
    internal interface BakeOps<Img> {
        fun decodeFrame(webpBytes: ByteArray): Img?
        fun decodeAndTrimBud(bytes: ByteArray): Img?
        fun createCanvas(width: Int, height: Int): CanvasHandle<Img>
        fun fitToSize(source: Img, sizePx: Int): Img
        fun encodeWebp(fitted: Img): ByteArray
        fun recycle(image: Img)
        fun writeEmergenceFrames(
            zip: ZipOutputStream,
            frameOut: ByteArrayOutputStream,
            startIndex: Int,
            totalFrames: Int,
            sizePx: Int,
            frontCase: Img,
            leftBud: Img?,
            rightBud: Img?,
        )
    }

    private class AndroidBakeOps(
        private val frameDecoder: (ByteArray) -> Bitmap?,
    ) : BakeOps<Bitmap> {
        override fun decodeFrame(webpBytes: ByteArray): Bitmap? = frameDecoder(webpBytes)

        override fun decodeAndTrimBud(bytes: ByteArray): Bitmap? =
            PodModelFrameBaker.decodeAndTrimBud(bytes)

        override fun createCanvas(width: Int, height: Int): CanvasHandle<Bitmap> {
            val canvasBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(canvasBitmap)
            val clearPaint = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            }
            val blendPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val overwritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
            }
            return object : CanvasHandle<Bitmap> {
                override val snapshot: Bitmap
                    get() = canvasBitmap

                override fun clearRect(left: Float, top: Float, right: Float, bottom: Float) {
                    canvas.drawRect(left, top, right, bottom, clearPaint)
                }

                override fun drawFrame(
                    frame: Bitmap,
                    left: Int,
                    top: Int,
                    right: Int,
                    bottom: Int,
                    blendWithPrevious: Boolean,
                ) {
                    val dstRect = Rect(left, top, right, bottom)
                    val paint = if (blendWithPrevious) blendPaint else overwritePaint
                    canvas.drawBitmap(frame, null, dstRect, paint)
                }

                override fun release() {
                    canvasBitmap.recycle()
                }
            }
        }

        override fun fitToSize(source: Bitmap, sizePx: Int): Bitmap =
            fitBitmapToSize(source, sizePx)

        override fun encodeWebp(fitted: Bitmap): ByteArray =
            compressFittedFrame(fitted)

        override fun recycle(image: Bitmap) {
            if (!image.isRecycled) image.recycle()
        }

        override fun writeEmergenceFrames(
            zip: ZipOutputStream,
            frameOut: ByteArrayOutputStream,
            startIndex: Int,
            totalFrames: Int,
            sizePx: Int,
            frontCase: Bitmap,
            leftBud: Bitmap?,
            rightBud: Bitmap?,
        ) {
            PodModelFrameBaker.writeBudEmergenceFrames(
                zip = zip,
                frameOut = frameOut,
                startIndex = startIndex,
                totalFrames = totalFrames,
                sizePx = sizePx,
                frontCase = frontCase,
                leftBud = leftBud,
                rightBud = rightBud,
            )
        }
    }

    /** 完整烘焙并打包为原生弹窗所需的两段式帧序列 ZIP 字节数组 */
    fun bakeWebpToZipBytes(
        bytes: ByteArray,
        sizePx: Int = PodModelFrameBaker.DEFAULT_SIZE_PX,
        leftBytes: ByteArray? = null,
        rightBytes: ByteArray? = null,
        frameCount: Int = PodModelFrameBaker.DEFAULT_FRAME_COUNT,
        intervalMs: Int = PodModelFrameBaker.DEFAULT_INTERVAL_MS,
        frameDecoder: (ByteArray) -> Bitmap? = { data ->
            BitmapFactory.decodeByteArray(data, 0, data.size)
        },
    ): ByteArray = bakeWebpWithOps(
        bytes = bytes,
        sizePx = sizePx,
        leftBytes = leftBytes,
        rightBytes = rightBytes,
        frameCount = frameCount,
        intervalMs = intervalMs,
        ops = AndroidBakeOps(frameDecoder),
    )

    internal fun <Img> bakeWebpWithOps(
        bytes: ByteArray,
        sizePx: Int = PodModelFrameBaker.DEFAULT_SIZE_PX,
        leftBytes: ByteArray? = null,
        rightBytes: ByteArray? = null,
        frameCount: Int = PodModelFrameBaker.DEFAULT_FRAME_COUNT,
        intervalMs: Int = PodModelFrameBaker.DEFAULT_INTERVAL_MS,
        ops: BakeOps<Img>,
    ): ByteArray {
        require(sizePx in 64..1024) { "Unsupported sizePx: $sizePx" }
        require(frameCount in 12..180) { "Unsupported frameCount: $frameCount" }
        val safeInterval = intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        val container = requireNotNull(parseWebpContainer(bytes)) {
            "Invalid WebP container"
        }

        val leftBud = leftBytes?.let(ops::decodeAndTrimBud)
        val rightBud = rightBytes?.let(ops::decodeAndTrimBud)
        val hasBudOverlay = leftBud != null || rightBud != null
        val turnaroundCount = if (hasBudOverlay) {
            minOf(PodModelFrameBaker.TURNAROUND_FRAMES_WITH_EMERGE, frameCount - 4).coerceAtLeast(2)
        } else {
            frameCount
        }

        try {
            // 静态单帧 WebP（无 ANMF 块）
            if (container.frames.isEmpty()) {
                val singleImage = requireNotNull(ops.decodeFrame(container.rawBytes)) {
                    "Failed decoding static WebP image"
                }
                var fittedFront: Img? = null
                try {
                    val fitted = ops.fitToSize(singleImage, sizePx).also { fittedFront = it }
                    val encoded = ops.encodeWebp(fitted)
                    if (!hasBudOverlay) {
                        return packFrameArchive(
                            encodedFrames = listOf(encoded, encoded),
                            width = sizePx,
                            height = sizePx,
                            intervalMs = safeInterval,
                            loopStartFrame = 0,
                        )
                    }

                    val archiveOut = ByteArrayOutputStream(frameCount * 18 * 1024)
                    val frameOut = ByteArrayOutputStream(32 * 1024)
                    ZipOutputStream(archiveOut).use { zip ->
                        zip.setLevel(Deflater.NO_COMPRESSION)
                        for (index in 0 until turnaroundCount) {
                            writeRawFrameEntry(zip, index, encoded)
                        }
                        ops.writeEmergenceFrames(
                            zip = zip,
                            frameOut = frameOut,
                            startIndex = turnaroundCount,
                            totalFrames = frameCount,
                            sizePx = sizePx,
                            frontCase = fitted,
                            leftBud = leftBud,
                            rightBud = rightBud,
                        )
                        writeManifestEntry(
                            zip = zip,
                            frameCount = frameCount,
                            intervalMs = safeInterval,
                            width = sizePx,
                            height = sizePx,
                            loopStartFrame = 0,
                        )
                    }
                    return archiveOut.toByteArray()
                } finally {
                    fittedFront?.let(ops::recycle)
                    ops.recycle(singleImage)
                }
            }

            val sampleIndices = planTurnaroundSampleIndices(
                durationsMs = container.frames.map { it.durationMs },
                sampleCount = turnaroundCount,
                defaultIntervalMs = safeInterval,
            )
            val neededFrameIndices = sampleIndices.toSet()
            val lastTurnaroundSourceIndex = sampleIndices.last()
            val maxSourceIndex = sampleIndices.maxOrNull() ?: (container.frames.size - 1)

            val canvas = ops.createCanvas(container.canvasWidth, container.canvasHeight)
            val encodedBySourceIndex = HashMap<Int, ByteArray>(neededFrameIndices.size)
            var frontCaseImage: Img? = null

            try {
                var prevFrame: WebpFrameChunk? = null
                for (index in 0..maxSourceIndex) {
                    val frame = container.frames[index]
                    if (prevFrame != null && prevFrame.disposeToBackground) {
                        // 按上一帧矩形区域清除为透明，避免弹窗背景出现残影或底色块
                        canvas.clearRect(
                            prevFrame.x.toFloat(),
                            prevFrame.y.toFloat(),
                            (prevFrame.x + prevFrame.width).toFloat(),
                            (prevFrame.y + prevFrame.height).toFloat(),
                        )
                    }

                    val singleWebp = buildSingleFrameWebp(frame, preserveAlpha = container.hasAlpha)
                    val frameImage = requireNotNull(ops.decodeFrame(singleWebp)) {
                        "Failed decoding ANMF frame #$index"
                    }
                    try {
                        canvas.drawFrame(
                            frame = frameImage,
                            left = frame.x,
                            top = frame.y,
                            right = frame.x + frame.width,
                            bottom = frame.y + frame.height,
                            blendWithPrevious = frame.blendWithPrevious,
                        )
                    } finally {
                        ops.recycle(frameImage)
                    }

                    if (index in neededFrameIndices) {
                        val fitted = ops.fitToSize(canvas.snapshot, sizePx)
                        val keepAsFrontCase = hasBudOverlay && index == lastTurnaroundSourceIndex
                        try {
                            encodedBySourceIndex[index] = ops.encodeWebp(fitted)
                            if (keepAsFrontCase) {
                                frontCaseImage = fitted
                            }
                        } finally {
                            if (!keepAsFrontCase) {
                                ops.recycle(fitted)
                            }
                        }
                    }
                    prevFrame = frame
                }

                val archiveOut = ByteArrayOutputStream(frameCount * 18 * 1024)
                val frameOut = ByteArrayOutputStream(32 * 1024)
                ZipOutputStream(archiveOut).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    sampleIndices.forEachIndexed { outIndex, sourceIdx ->
                        val encoded = requireNotNull(encodedBySourceIndex[sourceIdx]) {
                            "Missing encoded frame for source index $sourceIdx"
                        }
                        writeRawFrameEntry(zip, outIndex, encoded)
                    }
                    if (hasBudOverlay) {
                        val frontCase = requireNotNull(frontCaseImage) {
                            "Missing front-case frame for emergence stage"
                        }
                        ops.writeEmergenceFrames(
                            zip = zip,
                            frameOut = frameOut,
                            startIndex = turnaroundCount,
                            totalFrames = frameCount,
                            sizePx = sizePx,
                            frontCase = frontCase,
                            leftBud = leftBud,
                            rightBud = rightBud,
                        )
                    }
                    writeManifestEntry(
                        zip = zip,
                        frameCount = frameCount,
                        intervalMs = safeInterval,
                        width = sizePx,
                        height = sizePx,
                        loopStartFrame = 0,
                    )
                }
                return archiveOut.toByteArray()
            } finally {
                frontCaseImage?.let(ops::recycle)
                canvas.release()
            }
        } finally {
            leftBud?.let(ops::recycle)
            rightBud?.let(ops::recycle)
        }
    }

    /** 解析 RIFF WebP 容器，提取 VP8X、ANIM 与全部 ANMF 帧 */
    internal fun parseWebpContainer(bytes: ByteArray): ParsedWebpContainer? {
        if (!isArtworkWebp(bytes)) return null
        val riffDeclaredSize = readUInt32Le(bytes, 4)
        val riffLimit = minOf(bytes.size.toLong(), 8L + riffDeclaredSize).toInt()
        if (riffLimit < 12) return null

        var hasVp8x = false
        var isAnimated = false
        var hasAlpha = false
        var canvasWidth = 0
        var canvasHeight = 0
        var backgroundColor = 0
        var loopCount = 0
        var hasTopLevelImageChunk = false
        val frames = mutableListOf<WebpFrameChunk>()

        var offset = 12
        while (offset + 8 <= riffLimit) {
            val fourCc = readFourCc(bytes, offset)
            val chunkSize = readUInt32Le(bytes, offset + 4)
            val payloadStart = offset + 8
            val payloadEndLong = payloadStart.toLong() + chunkSize
            if (chunkSize < 0 || payloadEndLong > riffLimit) return null
            val payloadEnd = payloadEndLong.toInt()
            val sizeInt = chunkSize.toInt()

            when (fourCc) {
                CHUNK_VP8X -> {
                    if (sizeInt < 10) return null
                    hasVp8x = true
                    val flags = readUInt32Le(bytes, payloadStart).toInt()
                    hasAlpha = (flags and VP8X_FLAG_ALPHA) != 0
                    isAnimated = (flags and VP8X_FLAG_ANIMATION) != 0
                    canvasWidth = readUInt24Le(bytes, payloadStart + 4) + 1
                    canvasHeight = readUInt24Le(bytes, payloadStart + 7) + 1
                }
                CHUNK_ANIM -> {
                    if (sizeInt < 6) return null
                    backgroundColor = readInt32Le(bytes, payloadStart)
                    loopCount = readUInt16Le(bytes, payloadStart + 4)
                }
                CHUNK_ANMF -> {
                    val frame = parseAnmfChunk(bytes, payloadStart, payloadEnd) ?: return null
                    frames += frame
                }
                CHUNK_VP8 -> {
                    hasTopLevelImageChunk = true
                    if (!hasVp8x && sizeInt >= 10 &&
                        (bytes[payloadStart].toInt() and 1) == 0 &&
                        bytes[payloadStart + 3] == 0x9d.toByte() &&
                        bytes[payloadStart + 4] == 0x01.toByte() &&
                        bytes[payloadStart + 5] == 0x2a.toByte()
                    ) {
                        canvasWidth = readUInt16Le(bytes, payloadStart + 6) and 0x3FFF
                        canvasHeight = readUInt16Le(bytes, payloadStart + 8) and 0x3FFF
                    }
                }
                CHUNK_VP8L -> {
                    hasTopLevelImageChunk = true
                    if (!hasVp8x && sizeInt >= 5 && bytes[payloadStart] == 0x2F.toByte()) {
                        val header = readUInt32Le(bytes, payloadStart + 1).toInt()
                        canvasWidth = (header and 0x3FFF) + 1
                        canvasHeight = ((header ushr 14) and 0x3FFF) + 1
                        if (((header ushr 28) and 1) != 0) hasAlpha = true
                    }
                }
            }
            offset = payloadEnd + (sizeInt and 1)
        }

        if (frames.isNotEmpty()) {
            if (canvasWidth <= 0) canvasWidth = frames.maxOf { it.x + it.width }
            if (canvasHeight <= 0) canvasHeight = frames.maxOf { it.y + it.height }
            if (canvasWidth !in 1..MAX_CANVAS_DIM || canvasHeight !in 1..MAX_CANVAS_DIM) return null
            return ParsedWebpContainer(
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                isAnimated = isAnimated || frames.isNotEmpty(),
                hasAlpha = hasAlpha || frames.any { it.alphaChunkPayload != null },
                backgroundColor = backgroundColor,
                loopCount = loopCount,
                frames = frames,
                rawBytes = bytes,
            )
        }

        if (!hasTopLevelImageChunk) return null
        if (canvasWidth !in 1..MAX_CANVAS_DIM || canvasHeight !in 1..MAX_CANVAS_DIM) return null
        return ParsedWebpContainer(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            isAnimated = false,
            hasAlpha = hasAlpha,
            backgroundColor = backgroundColor,
            loopCount = loopCount,
            frames = emptyList(),
            rawBytes = bytes,
        )
    }

    private fun parseAnmfChunk(
        bytes: ByteArray,
        payloadStart: Int,
        payloadEnd: Int,
    ): WebpFrameChunk? {
        if (payloadEnd - payloadStart < 16) return null
        val frameX = readUInt24Le(bytes, payloadStart) * 2
        val frameY = readUInt24Le(bytes, payloadStart + 3) * 2
        val frameW = readUInt24Le(bytes, payloadStart + 6) + 1
        val frameH = readUInt24Le(bytes, payloadStart + 9) + 1
        val durationMs = readUInt24Le(bytes, payloadStart + 12)
        val flags = bytes[payloadStart + 15].toInt() and 0xFF
        val disposeToBackground = (flags and 0x01) != 0
        // WebP 规范：bit1 == 0 表示启用 alpha 混合（SRC_OVER），bit1 == 1 表示不混合直接覆盖（SRC）
        val blendWithPrevious = (flags and 0x02) == 0

        var alphaPayload: ByteArray? = null
        var imageFourCc: String? = null
        var imagePayload: ByteArray? = null

        var subOffset = payloadStart + 16
        while (subOffset + 8 <= payloadEnd) {
            val subFourCc = readFourCc(bytes, subOffset)
            val subSize = readUInt32Le(bytes, subOffset + 4)
            val subStart = subOffset + 8
            val subEndLong = subStart.toLong() + subSize
            if (subSize < 0 || subEndLong > payloadEnd) return null
            val subEnd = subEndLong.toInt()
            when (subFourCc) {
                CHUNK_ALPH -> alphaPayload = bytes.copyOfRange(subStart, subEnd)
                CHUNK_VP8, CHUNK_VP8L -> {
                    if (imagePayload == null) {
                        imageFourCc = subFourCc
                        imagePayload = bytes.copyOfRange(subStart, subEnd)
                    }
                }
            }
            subOffset = subEnd + (subSize.toInt() and 1)
        }

        val finalFourCc = imageFourCc ?: return null
        val finalPayload = imagePayload ?: return null
        if (frameW !in 1..MAX_CANVAS_DIM || frameH !in 1..MAX_CANVAS_DIM) return null
        return WebpFrameChunk(
            x = frameX,
            y = frameY,
            width = frameW,
            height = frameH,
            durationMs = durationMs,
            disposeToBackground = disposeToBackground,
            blendWithPrevious = blendWithPrevious,
            alphaChunkPayload = alphaPayload,
            imageChunkFourCc = finalFourCc,
            imageChunkPayload = finalPayload,
        )
    }

    /** 将单个 ANMF 帧数据组装为独立的合法静态单帧 WebP 字节数组 */
    internal fun buildSingleFrameWebp(
        frame: WebpFrameChunk,
        preserveAlpha: Boolean,
    ): ByteArray {
        val alphaChunkBytes = frame.alphaChunkPayload?.let { payload ->
            8 + payload.size + (payload.size and 1)
        } ?: 0
        val imageChunkBytes = 8 + frame.imageChunkPayload.size + (frame.imageChunkPayload.size and 1)
        val vp8xChunkBytes = 8 + 10
        val riffSize = 4 + vp8xChunkBytes + alphaChunkBytes + imageChunkBytes

        val out = ByteArrayOutputStream(8 + riffSize)
        out.writeAscii("RIFF")
        out.writeInt32Le(riffSize)
        out.writeAscii("WEBP")

        // 单帧 VP8X：仅保留 alpha 标志，清零动画及其余扩展标志
        val hasVp8lAlpha = frame.imageChunkFourCc == CHUNK_VP8L &&
            frame.imageChunkPayload.size >= 5 &&
            frame.imageChunkPayload[0] == 0x2F.toByte() &&
            ((readUInt32Le(frame.imageChunkPayload, 1).toInt() ushr 28) and 1) != 0
        val vp8xFlags = if (preserveAlpha || frame.alphaChunkPayload != null || hasVp8lAlpha) VP8X_FLAG_ALPHA else 0
        out.writeAscii(CHUNK_VP8X)
        out.writeInt32Le(10)
        out.writeInt32Le(vp8xFlags)
        out.writeUInt24Le(frame.width - 1)
        out.writeUInt24Le(frame.height - 1)

        frame.alphaChunkPayload?.let { payload ->
            out.writeChunk(CHUNK_ALPH, payload)
        }
        out.writeChunk(frame.imageChunkFourCc, frame.imageChunkPayload)
        return out.toByteArray()
    }

    /** 规划第一幕转圈采样索引：使用 easeInOutCubic 将 0f..1f 映射到源动画总时长 [0, totalDurationMs - 1] */
    internal fun planTurnaroundSampleIndices(
        durationsMs: List<Int>,
        sampleCount: Int,
        defaultIntervalMs: Int = PodModelFrameBaker.DEFAULT_INTERVAL_MS,
    ): List<Int> {
        require(durationsMs.isNotEmpty()) { "Animation has no frames" }
        require(sampleCount >= 2) { "Turnaround sampleCount must be >= 2" }
        val safeDefault = defaultIntervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        if (durationsMs.size == 1) {
            return List(sampleCount) { 0 }
        }

        val normalized = durationsMs.map { if (it <= 0) safeDefault else it }
        val totalDurationMs = normalized.fold(0L) { acc, d -> acc + d.toLong() }.coerceAtLeast(1L)
        val cumulativeEnds = LongArray(normalized.size)
        var acc = 0L
        for (i in normalized.indices) {
            acc += normalized[i].toLong()
            cumulativeEnds[i] = acc
        }

        val indices = ArrayList<Int>(sampleCount)
        for (step in 0 until sampleCount) {
            val linearT = step.toFloat() / (sampleCount - 1).toFloat()
            val easedT = VfxSceneHelper.easeInOutCubic(linearT)
            val timestamp = (easedT.toDouble() * (totalDurationMs - 1L).toDouble())
                .roundToLong()
                .coerceIn(0L, totalDurationMs - 1L)
            indices += findFrameAtTimestamp(cumulativeEnds, timestamp)
        }
        return indices
    }

    /** 规划重采样时间轴：保持动画总时长节奏并将帧数控制在安全上限以内 */
    internal fun planSampleTimeline(
        durationsMs: List<Int>,
        maxFrames: Int = MAX_BAKED_FRAMES,
        defaultIntervalMs: Int = PodModelFrameBaker.DEFAULT_INTERVAL_MS,
    ): FrameSamplePlan {
        require(durationsMs.isNotEmpty()) { "Animation has no frames" }
        val safeDefault = defaultIntervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        if (durationsMs.size == 1) {
            return FrameSamplePlan(intervalMs = safeDefault, sampleFrameIndices = listOf(0, 0))
        }

        val normalized = durationsMs.map { if (it <= 0) safeDefault else it }
        val distinct = normalized.distinct()
        if (distinct.size == 1 && distinct[0] in MIN_INTERVAL_MS..MAX_INTERVAL_MS && normalized.size <= maxFrames) {
            return FrameSamplePlan(
                intervalMs = distinct[0],
                sampleFrameIndices = normalized.indices.toList(),
            )
        }

        val totalDurationMs = normalized.fold(0L) { acc, d -> acc + d.toLong() }.coerceAtLeast(1L)
        var targetInterval = safeDefault
        var sampleCount = ceil(totalDurationMs.toDouble() / targetInterval).toInt().coerceAtLeast(2)
        if (sampleCount > maxFrames) {
            targetInterval = ceil(totalDurationMs.toDouble() / maxFrames).toInt()
                .coerceIn(safeDefault, MAX_INTERVAL_MS)
            sampleCount = ceil(totalDurationMs.toDouble() / targetInterval).toInt()
                .coerceIn(2, maxFrames)
        }

        val cumulativeEnds = LongArray(normalized.size)
        var acc = 0L
        for (i in normalized.indices) {
            acc += normalized[i].toLong()
            cumulativeEnds[i] = acc
        }

        val indices = ArrayList<Int>(sampleCount)
        for (step in 0 until sampleCount) {
            // 将采样时间点均匀映射到 [0, totalDurationMs - 1]，确保首尾帧与整体节奏不截断
            val timestamp = (step.toLong() * (totalDurationMs - 1L)) / (sampleCount - 1L)
            indices += findFrameAtTimestamp(cumulativeEnds, timestamp)
        }
        return FrameSamplePlan(intervalMs = targetInterval, sampleFrameIndices = indices)
    }

    private fun findFrameAtTimestamp(cumulativeEnds: LongArray, timestampMs: Long): Int {
        var lo = 0
        var hi = cumulativeEnds.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cumulativeEnds[mid] > timestampMs) {
                hi = mid
            } else {
                lo = mid + 1
            }
        }
        return lo
    }

    /** 将合成画布保持纵横比居中缩放到目标尺寸的 ARGB_8888 位图 */
    private fun fitBitmapToSize(source: Bitmap, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawColor(0, PorterDuff.Mode.CLEAR)
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val scale = min(sizePx.toFloat() / srcW.toFloat(), sizePx.toFloat() / srcH.toFloat())
        val dstW = srcW * scale
        val dstH = srcH * scale
        val left = (sizePx - dstW) * 0.5f
        val top = (sizePx - dstH) * 0.5f
        canvas.drawBitmap(source, null, RectF(left, top, left + dstW, top + dstH), paint)
        return output
    }

    /** 将缩放到目标尺寸的位图编码为有损 WebP */
    private fun compressFittedFrame(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream(32 * 1024)
        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, out)) {
            "Failed encoding WebP frame"
        }
        return out.toByteArray()
    }

    private fun writeRawFrameEntry(
        zip: ZipOutputStream,
        index: Int,
        encodedBytes: ByteArray,
    ) {
        zip.putNextEntry(ZipEntry("frame_%03d.webp".format(index)))
        zip.write(encodedBytes)
        zip.closeEntry()
    }

    private fun writeManifestEntry(
        zip: ZipOutputStream,
        frameCount: Int,
        intervalMs: Int,
        width: Int,
        height: Int,
        loopStartFrame: Int = 0,
    ) {
        val manifest = JSONObject().apply {
            put("version", PodModelFrameBaker.FORMAT_VERSION)
            put("frameCount", frameCount)
            put("intervalMs", intervalMs)
            put("frameIntervalMs", intervalMs)
            put("width", width)
            put("height", height)
            put("loopStartFrame", loopStartFrame)
        }
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write(manifest.toString().toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    /** 将编码后的 WebP 帧列表打包为与 PodImageLoader.parseFrameArchive 兼容的 ZIP 归档 */
    internal fun packFrameArchive(
        encodedFrames: List<ByteArray>,
        width: Int,
        height: Int,
        intervalMs: Int,
        loopStartFrame: Int = 0,
    ): ByteArray {
        require(encodedFrames.size >= 2) { "Frame archive requires at least 2 frames" }
        val archiveOut = ByteArrayOutputStream(encodedFrames.sumOf { it.size } + 512)
        ZipOutputStream(archiveOut).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            encodedFrames.forEachIndexed { index, frameBytes ->
                writeRawFrameEntry(zip, index, frameBytes)
            }
            writeManifestEntry(
                zip = zip,
                frameCount = encodedFrames.size,
                intervalMs = intervalMs,
                width = width,
                height = height,
                loopStartFrame = loopStartFrame,
            )
        }
        return archiveOut.toByteArray()
    }

    private fun readFourCc(bytes: ByteArray, offset: Int): String =
        String(bytes, offset, 4, StandardCharsets.US_ASCII)

    private fun readUInt16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt24Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUInt32Le(bytes: ByteArray, offset: Int): Long =
        readInt32Le(bytes, offset).toLong() and 0xFFFFFFFFL

    private fun ByteArrayOutputStream.writeAscii(text: String) {
        write(text.toByteArray(StandardCharsets.US_ASCII))
    }

    private fun ByteArrayOutputStream.writeInt32Le(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt24Le(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeChunk(fourCc: String, payload: ByteArray) {
        writeAscii(fourCc)
        writeInt32Le(payload.size)
        write(payload)
        if ((payload.size and 1) != 0) write(0)
    }
}
