package moe.chenxy.oppopods.hook.leaudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeAudioVolumeLogicTest {

    @Test
    fun `mergeGroupAddresses computes transitive closure and round-trips through prefs encoding`() {
        val step1 = LeAudioVolumeLogic.mergeGroupAddresses(
            existing = emptyMap(),
            observed = listOf("aa:bb:cc:00:00:01", "AA:BB:CC:00:00:02"),
        )
        val step2 = LeAudioVolumeLogic.mergeGroupAddresses(
            existing = step1,
            observed = listOf("aa:bb:cc:00:00:02", "aa:bb:cc:00:00:03"),
        )
        val withOtherDevice = LeAudioVolumeLogic.mergeGroupAddresses(
            existing = step2,
            observed = listOf("11:22:33:44:55:66", "11:22:33:44:55:67"),
        )

        val expectedEncoCluster = setOf(
            "AA:BB:CC:00:00:01",
            "AA:BB:CC:00:00:02",
            "AA:BB:CC:00:00:03",
        )
        assertEquals(expectedEncoCluster, withOtherDevice["AA:BB:CC:00:00:01"])
        assertEquals(expectedEncoCluster, withOtherDevice["AA:BB:CC:00:00:02"])
        assertEquals(expectedEncoCluster, withOtherDevice["AA:BB:CC:00:00:03"])
        assertEquals(
            setOf("11:22:33:44:55:66", "11:22:33:44:55:67"),
            withOtherDevice["11:22:33:44:55:66"],
        )

        val serialized = LeAudioVolumeLogic.serializeGroups(withOtherDevice)
        assertEquals(2, serialized.size)
        val restored = LeAudioVolumeLogic.deserializeGroups(serialized)
        assertEquals(withOtherDevice, restored)
    }

    @Test
    fun `isTargetAddress recognizes persisted secondary LE earbud and revokes immediately when deselected`() {
        val primary = "AA:BB:CC:00:00:01"
        val secondaryLe = "AA:BB:CC:00:00:02"
        val unrelated = "DE:AD:BE:EF:00:01"
        val knownGroups = LeAudioVolumeLogic.mergeGroupAddresses(
            existing = emptyMap(),
            observed = listOf(primary, secondaryLe),
        )

        assertTrue(
            LeAudioVolumeLogic.isTargetAddress(
                address = secondaryLe.lowercase(),
                selectedAddresses = setOf(primary),
                knownGroups = knownGroups,
            )
        )
        assertFalse(
            LeAudioVolumeLogic.isTargetAddress(
                address = unrelated,
                selectedAddresses = setOf(primary),
                knownGroups = knownGroups,
            )
        )
        // Unchecking the primary address in settings must immediately stop matching the secondary bud.
        assertFalse(
            LeAudioVolumeLogic.isTargetAddress(
                address = secondaryLe,
                selectedAddresses = emptySet(),
                knownGroups = knownGroups,
            )
        )
    }

    @Test
    fun `shouldBlockInternalForbidden protects VCP and CSIP when group wants LE but yields to user LE off`() {
        val primary = "AA:BB:CC:00:00:01"
        val secondary = "AA:BB:CC:00:00:02"
        val group = listOf(primary, secondary)

        // PhonePolicy or cascaded LeAudioService disabling VCP/CSIP on Dual-Mode group -> must block.
        assertTrue(
            LeAudioVolumeLogic.shouldBlockInternalForbidden(
                profile = LeAudioVolumeLogic.PROFILE_VOLUME_CONTROL,
                fixPolicy = true,
                isPaused = false,
                explicitUserAction = true,
                fromLePolicy = true,
                userOffKeys = emptySet(),
                deviceAddress = secondary,
                groupAddresses = group,
                groupWantsLe = true,
            )
        )
        assertTrue(
            LeAudioVolumeLogic.shouldBlockInternalForbidden(
                profile = LeAudioVolumeLogic.PROFILE_CSIP,
                fixPolicy = true,
                isPaused = false,
                explicitUserAction = false,
                fromLePolicy = false,
                userOffKeys = emptySet(),
                deviceAddress = secondary,
                groupAddresses = group,
                groupWantsLe = true,
            )
        )

        // When user explicitly turned off LE Audio (22) on the primary bud, VCP/CSIP must be allowed to disable.
        assertFalse(
            LeAudioVolumeLogic.shouldBlockInternalForbidden(
                profile = LeAudioVolumeLogic.PROFILE_VOLUME_CONTROL,
                fixPolicy = true,
                isPaused = false,
                explicitUserAction = false,
                fromLePolicy = true,
                userOffKeys = setOf("$primary/${LeAudioVolumeLogic.PROFILE_LE_AUDIO}"),
                deviceAddress = secondary,
                groupAddresses = group,
                groupWantsLe = false,
            )
        )
    }

    @Test
    fun `profilesToRepairForLeMember repairs forbidden LEA and forbidden or unknown VCP and CSIP`() {
        val primary = "AA:BB:CC:00:00:01"
        val secondary = "AA:BB:CC:00:00:02"
        val group = listOf(primary, secondary)

        val repairs = LeAudioVolumeLogic.profilesToRepairForLeMember(
            isClassicOnly = false,
            groupWantsLe = true,
            userOffKeys = emptySet(),
            memberAddress = secondary,
            groupAddresses = group,
            leaPolicy = LeAudioVolumeLogic.POLICY_FORBIDDEN,
            vcPolicy = LeAudioVolumeLogic.POLICY_FORBIDDEN,
            csipPolicy = LeAudioVolumeLogic.POLICY_UNKNOWN,
        )
        assertEquals(
            listOf(
                LeAudioVolumeLogic.PROFILE_LE_AUDIO,
                LeAudioVolumeLogic.PROFILE_VOLUME_CONTROL,
                LeAudioVolumeLogic.PROFILE_CSIP,
            ),
            repairs,
        )

        // Classic-only BR/EDR record must never receive LE profile policies.
        assertTrue(
            LeAudioVolumeLogic.profilesToRepairForLeMember(
                isClassicOnly = true,
                groupWantsLe = true,
                userOffKeys = emptySet(),
                memberAddress = primary,
                groupAddresses = group,
                leaPolicy = LeAudioVolumeLogic.POLICY_FORBIDDEN,
                vcPolicy = LeAudioVolumeLogic.POLICY_FORBIDDEN,
                csipPolicy = LeAudioVolumeLogic.POLICY_FORBIDDEN,
            ).isEmpty()
        )

        // Already-allowed VCP/CSIP produces no redundant writes.
        assertTrue(
            LeAudioVolumeLogic.profilesToRepairForLeMember(
                isClassicOnly = false,
                groupWantsLe = true,
                userOffKeys = emptySet(),
                memberAddress = secondary,
                groupAddresses = group,
                leaPolicy = LeAudioVolumeLogic.POLICY_ALLOWED,
                vcPolicy = LeAudioVolumeLogic.POLICY_ALLOWED,
                csipPolicy = LeAudioVolumeLogic.POLICY_ALLOWED,
            ).isEmpty()
        )
    }

    @Test
    fun `shouldDeferGroupActivation waits for second earbud and VCP unless fallback settle timer fires`() {
        // Only 1 of 2 earbuds connected so far -> defer immediate activation.
        assertTrue(
            LeAudioVolumeLogic.shouldDeferGroupActivation(
                allLeConnected = true,
                connectedLeCount = 1,
                desiredGroupSize = 2,
                connectedVcCount = 1,
                allowFallback = false,
            )
        )
        // Both earbuds connected to LEA, but second earbud's VCP GATT discovery not finished -> defer.
        assertTrue(
            LeAudioVolumeLogic.shouldDeferGroupActivation(
                allLeConnected = true,
                connectedLeCount = 2,
                desiredGroupSize = 2,
                connectedVcCount = 1,
                allowFallback = false,
            )
        )
        // Both earbuds connected to LEA and both VCP clients ready -> activate immediately.
        assertFalse(
            LeAudioVolumeLogic.shouldDeferGroupActivation(
                allLeConnected = true,
                connectedLeCount = 2,
                desiredGroupSize = 2,
                connectedVcCount = 2,
                allowFallback = false,
            )
        )
        // Single earbud out of case after settle timeout (allowFallback = true) -> allow activation.
        assertFalse(
            LeAudioVolumeLogic.shouldDeferGroupActivation(
                allLeConnected = true,
                connectedLeCount = 1,
                desiredGroupSize = 2,
                connectedVcCount = 1,
                allowFallback = true,
            )
        )
    }

    @Test fun settleAllowsSingleEarButNotAnEmptyGroup() {
        assertFalse(LeAudioVolumeLogic.shouldDeferGroupActivation(false, 1, 2, 0, true))
        assertTrue(LeAudioVolumeLogic.shouldDeferGroupActivation(false, 1, 2, 0, false))
        assertTrue(LeAudioVolumeLogic.shouldDeferGroupActivation(false, 0, 2, 0, true))
    }

    @Test fun activationLeavesExistingOutputsAndUnknownStateAlone() {
        assertTrue(LeAudioVolumeLogic.canActivateGroup(4, -1, false))
        assertFalse(LeAudioVolumeLogic.canActivateGroup(4, 4, false))
        assertFalse(LeAudioVolumeLogic.canActivateGroup(4, 1, false))
        assertFalse(LeAudioVolumeLogic.canActivateGroup(4, null, false))
        assertFalse(LeAudioVolumeLogic.canActivateGroup(4, -1, true))
        assertFalse(LeAudioVolumeLogic.canActivateGroup(-1, -1, false))
    }

    @Test fun subProfileReconnectHonorsEachUserChoice() {
        val disabled = setOf("A/23", "B/25", "C/22")
        assertFalse(LeAudioVolumeLogic.mayConnectSubProfile("a", 23, disabled))
        assertTrue(LeAudioVolumeLogic.mayConnectSubProfile("A", 25, disabled))
        assertFalse(LeAudioVolumeLogic.mayConnectSubProfile("B", 25, disabled))
        assertFalse(LeAudioVolumeLogic.mayConnectSubProfile("C", 23, disabled))
        assertFalse(LeAudioVolumeLogic.mayConnectSubProfile("C", 25, disabled))
    }

    @Test fun explicitVolumeIncludesMuteAndRejectsOutOfRange() {
        assertEquals(0, LeAudioVolumeLogic.syncVolume(0, 80, 170))
        assertEquals(255, LeAudioVolumeLogic.syncVolume(255, 80, 170))
        assertNull(LeAudioVolumeLogic.syncVolume(-1, 80, 170))
        assertNull(LeAudioVolumeLogic.syncVolume(256, 80, 170))
    }

    @Test fun unknownGroupDoesNotBorrowPhoneVolume() {
        assertNull(LeAudioVolumeLogic.syncVolume(null, null, 170))
        assertNull(LeAudioVolumeLogic.syncVolume(null, -1, 170))
        assertEquals(60, LeAudioVolumeLogic.syncVolume(null, 60, 100))
        assertEquals(60, LeAudioVolumeLogic.syncVolume(null, 80, 60))
        assertEquals(60, LeAudioVolumeLogic.syncVolume(null, 60, -1))
    }

    @Test fun xiaomiBundledHfpOffIsLimitedToTheSameCallerAndDevice() {
        val transition = LeAudioHfpTransition()
        transition.begin("X3", 10, 1000L, true)
        assertFalse(transition.covers("Clip", 10, 1010L))
        assertFalse(transition.covers("X3", 99, 1020L))
        assertTrue(transition.covers("X3", 10, 1040L))
        assertFalse(transition.covers("X3", 10, 1301L))
    }

    @Test fun duplicateWritesFifteenMillisecondsApartDoNotExtendTheWindow() {
        val transition = LeAudioHfpTransition()
        transition.begin("X3", 10, 46788L, true)
        assertTrue(transition.covers("X3", 10, 46814L))
        assertTrue(transition.covers("X3", 10, 46829L))
        assertTrue(transition.covers("X3", 10, 47087L))
        assertFalse(transition.covers("X3", 10, 47089L))
    }

    @Test fun userOffAndLateOrCancelledWritesStayEffective() {
        val transition = LeAudioHfpTransition()
        transition.begin("X3", 10, 0L, false)
        assertFalse(transition.covers("X3", 10, 40L))
        transition.begin("X3", 10, 0L, true)
        assertFalse(transition.covers("X3", 10, 301L))
        transition.begin("X3", 10, 500L, true)
        transition.begin("X3", 10, 510L, false)
        assertFalse(transition.covers("X3", 10, 520L))
        transition.begin("X3", 10, 600L, true)
        transition.clear()
        assertFalse(transition.covers("X3", 10, 640L))
    }
}
