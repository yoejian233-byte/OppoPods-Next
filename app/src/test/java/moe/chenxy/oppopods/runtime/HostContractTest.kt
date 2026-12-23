package moe.chenxy.oppopods.runtime

import moe.chenxy.oppopods.runtime.HostContract.Action
import org.junit.Assert.*
import org.junit.Test

class HostContractTest {
    private val bt = HostContract.BT
    private val current = HostContract.revisions.getValue(bt)
    private val previous = if (current.startsWith("a")) "b".repeat(32) else "a".repeat(32)

    @Test fun onlyVersionedHostMetadataCanTriggerResidentCheck() {
        assertEquals(current, HostContract.parseMetadata("v1:$current"))
        assertNull(HostContract.parseMetadata("v2:$current"))
        assertNull(HostContract.parseMetadata(current))
        assertNull(HostContract.parseMetadata("v1:"))
        assertNull(HostContract.parseMetadata(null))
    }

    @Test fun appVersionDoesNotInvalidateAnUnchangedHost() {
        for ((pkg, digest) in HostContract.revisions) {
            assertTrue(digest.matches(Regex("[a-f0-9]{32}")))
            assertEquals(Action.KEEP, HostContract.decide(pkg, pkg, digest, "", true, false))
            assertEquals(Action.KEEP, HostContract.decide(pkg, pkg, digest, "", false, true))
        }
    }

    @Test fun changedHostReloadsAtMostOnceAndDefersDuringAudio() {
        assertEquals(Action.DEFER, HostContract.decide(bt, bt, previous, "", true, false))
        assertEquals(Action.RELOAD, HostContract.decide(bt, bt, previous, "", false, false))
        assertEquals(Action.ALREADY_REQUESTED, HostContract.decide(bt, bt, previous, "", false, true))
    }

    @Test fun noReplyOrBadFingerprintCannotTriggerReload() {
        for (digest in listOf(null, "", "old", "z".repeat(32))) {
            assertEquals(Action.UNKNOWN, HostContract.decide(bt, bt, digest, "", false, false))
        }
        assertEquals(Action.UNKNOWN, HostContract.decide(bt, "$bt.fake", previous, "", false, false))
        assertEquals(Action.UNKNOWN, HostContract.decide("other", "other", previous, "", false, false))
    }

    @Test fun onlyAnIdentifiedLegacyBluetoothMainProcessCanMigrate() {
        assertEquals(Action.MIGRATE, HostContract.decide(bt, bt, null, "A2DP ×4", false, false))
        assertEquals(Action.UNKNOWN, HostContract.decide(bt, "$bt:child", null, "A2DP ×4", false, false))
        assertEquals(Action.DEFER, HostContract.decide(bt, bt, null, "A2DP ×4", true, false))
        assertEquals(Action.ALREADY_REQUESTED, HostContract.decide(bt, bt, null, "A2DP ×4", false, true))
    }

    @Test fun separateUiProcessUsesOnlyItsOwnHostRevision() {
        val pkg = "com.milink.service"
        val ui = "$pkg:ui"
        assertTrue(HostContract.matchesProcess(pkg, ui))
        assertEquals(Action.KEEP, HostContract.decide(pkg, ui, HostContract.revisions[pkg], "", false, false))
        assertEquals(Action.UNKNOWN, HostContract.decide(bt, ui, current, "", false, false))
    }
}
