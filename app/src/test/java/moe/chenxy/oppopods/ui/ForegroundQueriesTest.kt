package moe.chenxy.oppopods.ui

import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundQueriesTest {
    @Test fun resumeDropsOnlyAbsentDevicesAndResolvesLeAliases() {
        val x3 = "AA:BB:CC:DD:EE:FF"
        val clip = "12:34:56:78:90:AB"
        val le = "11:22:33:44:55:66"
        val roles = EarphoneAddresses.decode(listOf("$le=$x3"))
        val old = ConnectedEarphones().connected(roles, x3).connected(roles, clip)
        assertEquals(setOf(clip), old.missingFrom(roles, listOf(le)))
        assertEquals(setOf(x3), old.missingFrom(roles, listOf(clip)))
        assertEquals(setOf(x3, clip), old.missingFrom(roles, emptyList()))
        assertTrue(old.missingFrom(roles, listOf(x3, clip)).isEmpty())
    }

    @Test fun sameCardBurstMergesWithoutDelayingTheNextRefresh() {
        val queries = ForegroundQueries()
        assertTrue(queries.allow("AA", 100))
        repeat(299) { assertFalse(queries.allow("aa", 101L + it)) }
        assertTrue(queries.allow("AA", 400))
        assertTrue(queries.allow("AA", 30_400))
    }

    @Test fun fastSwitchResumeAndListAreDistinctRequests() {
        val queries = ForegroundQueries()
        assertTrue(queries.allow(null, 0))
        assertFalse(queries.allow(null, 1))
        assertTrue(queries.allow("X3", 2))
        assertTrue(queries.allow("Clip2", 3))
        assertTrue(queries.allow("X3", 4))
        queries.pause()
        assertTrue(queries.allow("X3", 5))
        assertTrue(queries.allow(null, 6))
    }
}
