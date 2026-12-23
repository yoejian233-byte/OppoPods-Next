package moe.chenxy.oppopods.hook.leaudio

import org.junit.Assert.*
import org.junit.Test

class LeAudioSessionsTest {
    private val sessions = LeAudioSessions()

    @Test fun twoHeadsetsSettleIndependentlyAndOneBudCanStayInCase() {
        val a = sessions.connected("X3-L", "X3")!!
        val b = sessions.connected("Clip-R", "Clip")!!
        assertNull(sessions.connected("X3-R", "X3"))
        assertNull(sessions.disconnected("X3-L"))
        assertTrue(sessions.claim("X3", a))
        assertFalse(sessions.claim("X3", a))
        assertTrue(sessions.claim("Clip", b))
        assertEquals("X3", sessions.disconnected("X3-R"))
        assertTrue(sessions.online("Clip"))
    }

    @Test fun oldTimersCannotConnectAfterDisconnectOrConfigurationReset() {
        val old = sessions.connected("L", "X3")!!
        sessions.disconnected("L")
        val current = sessions.connected("L", "X3")!!
        assertFalse(sessions.claim("X3", old))
        assertTrue(sessions.claim("X3", current))
        val other = sessions.connected("R", "Clip")!!
        assertEquals(setOf("X3", "Clip"), sessions.reset())
        assertFalse(sessions.claim("Clip", other))
        assertFalse(sessions.online("X3"))
    }

    @Test fun explicitDisconnectOrClassicArrivalCancelsOnlyOneGroup() {
        val first = sessions.connected("L", "A")!!
        val second = sessions.connected("R", "B")!!
        sessions.cancel("A")
        assertFalse(sessions.claim("A", first))
        assertNull(sessions.connected("L", "A"))
        assertTrue(sessions.claim("B", second))
    }

    @Test fun ambiguousUnselectedAndLiveMappedEndpointsNeverGetAFallback() {
        val groups = listOf(setOf("A", "L", "R"), setOf("B", "X"), setOf("C", "D", "Y"))
        val result = LeAudioSessions.fallbackMappings(
            groups + groups, setOf("A", "C"), setOf("A", "B", "C", "D"),
            setOf("L", "R", "X", "Y"), setOf("L"),
        )
        assertEquals(listOf("R=A"), result)
    }
}
