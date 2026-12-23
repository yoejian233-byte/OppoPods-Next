package moe.chenxy.oppopods.hook

import moe.chenxy.melody.core.protocol.OpoCodecType
import moe.chenxy.oppopods.bluetooth.HiresCodecResult
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.pods.HiResCoordinationPolicy
import moe.chenxy.oppopods.pods.HiResCoordinationPolicy.HiResReconcileAction
import moe.chenxy.oppopods.pods.HiResCoordinationPolicy.SpatialChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiResLhdcPolicyTest {
    @Test fun spatialRequestsRequireConfirmationBeforeTurningOffActiveHiRes() {
        assertEquals(SpatialChange.CONFIRM, HiResCoordinationPolicy.spatialChange(true, true, false, false))
        assertEquals(SpatialChange.TURN_OFF_HI_RES, HiResCoordinationPolicy.spatialChange(true, true, false, true))
        assertEquals(SpatialChange.APPLY, HiResCoordinationPolicy.spatialChange(true, false, false, false))
        assertEquals(SpatialChange.APPLY, HiResCoordinationPolicy.spatialChange(true, false, false, true))
    }

    @Test fun spatialRequestsWaitForHiResReadbackAndAnInProgressSwitch() {
        assertEquals(SpatialChange.WAIT, HiResCoordinationPolicy.spatialChange(true, null, false, true))
        assertEquals(SpatialChange.WAIT, HiResCoordinationPolicy.spatialChange(true, false, true, true))
        assertEquals(SpatialChange.WAIT, HiResCoordinationPolicy.spatialChange(true, true, true, true))
        assertEquals(SpatialChange.APPLY, HiResCoordinationPolicy.spatialChange(false, null, true, false))
    }

    @Test
    fun `X3 low latency V3 permits a codec change to V5 or AAC`() {
        val v3 = "extended:327273495295"
        assertFalse(A2dpLhdcHelper.blocksLowLatencyRetune(true, v3, "extended:327307049727"))
        assertFalse(A2dpLhdcHelper.blocksLowLatencyRetune(true, v3, "extended:2"))
    }

    @Test
    fun `keep low latency parameters unchanged for implicit and explicit same codec requests`() {
        val v3 = "extended:327273495295"
        assertTrue(A2dpLhdcHelper.blocksLowLatencyRetune(true, v3, v3))
        assertTrue(A2dpLhdcHelper.blocksLowLatencyRetune(true, v3, null))
        assertFalse(A2dpLhdcHelper.blocksLowLatencyRetune(false, v3, v3))
    }

    @Test
    fun `whitelist cleaner removes target mac regardless of case and position`() {
        val target = "A8:E6:E8:D2:82:14"
        assertEquals(
            "00:bb:43:1c:e8:c5;",
            A2dpLhdcHelper.cleanLhdcWhitelistProperty("00:bb:43:1c:e8:c5;a8:e6:e8:d2:82:14;", target),
        )
        assertEquals(
            "00:bb:43:1c:e8:c5;40:72:18:d1:66:7d",
            A2dpLhdcHelper.cleanLhdcWhitelistProperty("a8:e6:e8:d2:82:14;00:bb:43:1c:e8:c5;40:72:18:d1:66:7d", target),
        )
        assertEquals(
            "",
            A2dpLhdcHelper.cleanLhdcWhitelistProperty("a8:e6:e8:d2:82:14;", target),
        )
        assertEquals(
            "00:bb:43:1c:e8:c5;",
            A2dpLhdcHelper.cleanLhdcWhitelistProperty("00:bb:43:1c:e8:c5;", target),
        )
        assertEquals("", A2dpLhdcHelper.cleanLhdcWhitelistProperty("", target))
    }

    @Test
    fun `dual device routing allows active device even when multiple earbuds are connected`() {
        val clip2 = "A8:E6:E8:D2:82:14"
        val x3 = "40:72:18:D1:66:7D"

        assertTrue(A2dpLhdcHelper.canRouteActiveDevice(clip2, clip2, listOf(x3, clip2), sharing = false))
        assertTrue(A2dpLhdcHelper.canRouteActiveDevice(clip2, clip2.lowercase(), listOf(x3, clip2), sharing = false))
        assertFalse(A2dpLhdcHelper.canRouteActiveDevice(clip2, x3, listOf(x3, clip2), sharing = false))
        assertFalse(A2dpLhdcHelper.canRouteActiveDevice(clip2, clip2, listOf(x3, clip2), sharing = true))
        assertFalse(A2dpLhdcHelper.canRouteActiveDevice(clip2, clip2, listOf(x3), sharing = false))
    }

    @Test
    fun `best lhdc candidate prefers V5 over V3 and rejects non-lhdc lists`() {
        val aac = A2dpLhdcHelper.LhdcCandidateInfo(1, "AAC", 0x03, 0x01, 0x02)
        val v3 = A2dpLhdcHelper.LhdcCandidateInfo(13, "LHDC V3", 0x0A, 0x06, 0x02)
        val v5 = A2dpLhdcHelper.LhdcCandidateInfo(19, "LHDC V5", 0x2A, 0x06, 0x02)

        assertEquals(2, A2dpLhdcHelper.selectBestLhdcCandidateIndex(listOf(aac, v3, v5)))
        assertEquals(1, A2dpLhdcHelper.selectBestLhdcCandidateIndex(listOf(aac, v3)))
        assertEquals(-1, A2dpLhdcHelper.selectBestLhdcCandidateIndex(listOf(aac)))
    }

    @Test
    fun `target format selection always emits single bits and avoids 44_1k fallback when 48k supported`() {
        val aac44Format = A2dpLhdcHelper.selectLhdcTargetFormat(
            capabilityRates = 1 or 2 or 8 or 32,
            capabilityBits = A2dpPreferences.BITS_16 or A2dpPreferences.BITS_24 or A2dpPreferences.BITS_32,
            capabilityChannels = 1 or 2,
            currentRate = 1,
            currentBits = A2dpPreferences.BITS_16,
            currentChannel = 2,
        )
        assertEquals(A2dpPreferences.RATE_48_KHZ, aac44Format.rate)
        assertEquals(A2dpPreferences.BITS_24, aac44Format.bits)
        assertEquals(2, aac44Format.channel)
        assertEquals(1, Integer.bitCount(aac44Format.rate))
        assertEquals(1, Integer.bitCount(aac44Format.bits))
        assertEquals(1, Integer.bitCount(aac44Format.channel))

        val highRateFormat = A2dpLhdcHelper.selectLhdcTargetFormat(
            capabilityRates = 2 or 8 or 32,
            capabilityBits = A2dpPreferences.BITS_24 or A2dpPreferences.BITS_32,
            capabilityChannels = 2,
            currentRate = 8,
            currentBits = A2dpPreferences.BITS_32,
            currentChannel = 2,
        )
        assertEquals(8, highRateFormat.rate)
        assertEquals(A2dpPreferences.BITS_32, highRateFormat.bits)
        assertEquals(2, highRateFormat.channel)
    }

    @Test
    fun `link memory preserves lhdcQuality and blocks default AAC overwrite while protected`() {
        val record = A2dpLhdcHelper.LinkMemoryRecord("legacy:19", 8, 2, 2, lhdcQuality = 9)
        val encoded = A2dpLhdcHelper.encodeLinkMemory(record)
        assertEquals("legacy:19|8|2|2|9", encoded)
        assertEquals(record, A2dpLhdcHelper.decodeLinkMemory(encoded))

        val legacyFourPart = A2dpLhdcHelper.decodeLinkMemory("legacy:19|2|2|2")
        assertEquals(A2dpLhdcHelper.LinkMemoryRecord("legacy:19", 2, 2, 2, null), legacyFourPart)
        assertNull(A2dpLhdcHelper.decodeLinkMemory("broken"))

        // 当记忆为 LHDC 且恢复尚未完成/处于 Hi-Res 时，禁止 AAC 覆盖
        assertTrue(
            A2dpLhdcHelper.shouldProtectSavedLhdcLink(
                saved = record,
                currentCodecId = "legacy:1",
                currentCodecName = "AAC",
                hiresActive = false,
                hiresPending = false,
                hiResDesired = false,
                restoreIncompleteOrBlocked = true,
            ),
        )
        assertTrue(
            A2dpLhdcHelper.shouldProtectSavedLhdcLink(
                saved = null,
                currentCodecId = "legacy:1",
                currentCodecName = "AAC",
                hiresActive = false,
                hiresPending = false,
                hiResDesired = true,
                restoreIncompleteOrBlocked = false,
            ),
        )
        // 链路已切换为 LHDC 时允许刷新写入
        assertFalse(
            A2dpLhdcHelper.shouldProtectSavedLhdcLink(
                saved = A2dpLhdcHelper.LinkMemoryRecord("legacy:1", 1, 1, 2),
                currentCodecId = "legacy:19",
                currentCodecName = "LHDC V5",
                hiresActive = true,
                hiresPending = false,
                hiResDesired = true,
                restoreIncompleteOrBlocked = false,
            ),
        )
    }

    @Test
    fun `reconcile policy avoids self-lock when desired mismatches reported state`() {
        // 耳机报 true 但用户想要关闭：直接 RESTORE_DESIRED，不能先锁住 codec 请求
        assertEquals(
            HiResReconcileAction.RESTORE_DESIRED,
            HiResCoordinationPolicy.decideHiResReconcileAction(
                reportedEnabled = true,
                desired = false,
                spatialBlocked = false,
                writeSettled = true,
                reconcileIntervalElapsed = true,
                restoreAttempts = 0,
                maxRestoreAttempts = 2,
                operationInFlight = false,
            ),
        )
        // 耳机报 false 但用户记忆为 true，未超限时触发自动恢复
        assertEquals(
            HiResReconcileAction.RESTORE_DESIRED,
            HiResCoordinationPolicy.decideHiResReconcileAction(
                reportedEnabled = false,
                desired = true,
                spatialBlocked = false,
                writeSettled = true,
                reconcileIntervalElapsed = true,
                restoreAttempts = 1,
                maxRestoreAttempts = 2,
                operationInFlight = false,
            ),
        )
        // 空间音频互斥生效时禁止恢复并清锁
        assertEquals(
            HiResReconcileAction.CLEAR_CODEC_LOCK,
            HiResCoordinationPolicy.decideHiResReconcileAction(
                reportedEnabled = false,
                desired = true,
                spatialBlocked = true,
                writeSettled = true,
                reconcileIntervalElapsed = true,
                restoreAttempts = 0,
                maxRestoreAttempts = 2,
                operationInFlight = false,
            ),
        )
        // 达到恢复上限时只按当前真值维护锁，而不抹掉持久化偏好
        assertEquals(
            HiResReconcileAction.CLEAR_CODEC_LOCK,
            HiResCoordinationPolicy.decideHiResReconcileAction(
                reportedEnabled = false,
                desired = true,
                spatialBlocked = false,
                writeSettled = true,
                reconcileIntervalElapsed = true,
                restoreAttempts = 2,
                maxRestoreAttempts = 2,
                operationInFlight = false,
            ),
        )
    }

    @Test
    fun `bud Hi-Res write requires LHDC confirmation when enabling and chooses 0x041A properly`() {
        assertTrue(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, HiresCodecResult.APPLIED))
        assertTrue(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, HiresCodecResult.ALREADY_LHDC))
        assertFalse(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, HiresCodecResult.UNSUPPORTED))
        assertFalse(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, HiresCodecResult.TIMEOUT))
        assertFalse(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, HiresCodecResult.INACTIVE))
        assertFalse(HiResCoordinationPolicy.shouldSendBudHiResCommand(true, null))
        assertTrue(HiResCoordinationPolicy.shouldSendBudHiResCommand(false, null))

        assertEquals(
            OpoCodecType.LHDC_V5,
            HiResCoordinationPolicy.selectOpoHighAudioCodecType(
                setOf(OpoCodecType.SBC, OpoCodecType.AAC, OpoCodecType.LHDC_V3, OpoCodecType.LHDC_V5),
                currentOpoCodec = OpoCodecType.AAC,
            ),
        )
        assertEquals(
            OpoCodecType.LHDC_V3,
            HiResCoordinationPolicy.selectOpoHighAudioCodecType(
                setOf(OpoCodecType.SBC, OpoCodecType.AAC, OpoCodecType.LHDC_V3),
                currentOpoCodec = OpoCodecType.AAC,
            ),
        )
        assertTrue(
            HiResCoordinationPolicy.shouldUseHighAudioCommand(
                protocolBitmapReceived = true,
                supportsSetHighAudio = true,
                supportsSetFeatureSwitch = true,
                featureWriteRejected = true,
            ),
        )
        assertFalse(
            HiResCoordinationPolicy.shouldUseHighAudioCommand(
                protocolBitmapReceived = true,
                supportsSetHighAudio = true,
                supportsSetFeatureSwitch = true,
                featureWriteRejected = false,
            ),
        )
    }
}
