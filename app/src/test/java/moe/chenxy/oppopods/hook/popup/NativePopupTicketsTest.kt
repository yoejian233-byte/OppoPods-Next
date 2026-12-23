package moe.chenxy.oppopods.hook.popup

import moe.chenxy.oppopods.hook.popup.NativePopupTickets.Event
import org.junit.Assert.*
import org.junit.Test

class NativePopupTicketsTest {
    @Test fun switchingFromClipToX3WaitsForOnlyTheLatestLiveRequest() {
        val pending = PendingPopup<Any>()
        val oldWindow = tickets.start("Clip2")
        val request = Any()
        pending.defer("X3", request)
        tickets.retire(oldWindow)
        pending.cancel("Clip2")
        assertSame(request, pending.takeIfCurrent(request))
        val current = tickets.start("X3")
        assertEquals(Event.IGNORE, tickets.event(oldWindow, false))
        assertTrue(tickets.isCurrent(current))
        pending.defer("X3", request)
        val next = Any()
        pending.defer("Clip2", next)
        assertNull(pending.takeIfCurrent(request))
        pending.cancel("clip2")
        assertNull(pending.takeIfCurrent(next))
    }

    private val tickets = NativePopupTickets()

    @Test fun closeBeforeUiRegistrationInvalidatesLaunch() {
        val id = tickets.start("Clip2")
        assertTrue(tickets.isCurrent(id))
        assertEquals(id, tickets.retire(tickets.forClose("clip2")!!)?.id)
        assertFalse(tickets.isCurrent(id))
        assertEquals(Event.IGNORE, tickets.event(id, created = false))
    }

    @Test fun closeDuringCreationRequiresTargetedSecondClose() {
        val id = tickets.start("X3")
        tickets.retire(id)
        assertEquals(Event.CLOSE_STALE, tickets.event(id, created = true))
        assertEquals(Event.IGNORE, tickets.event(id, created = false))
        assertNull(tickets.forClose("X3"))
    }

    @Test fun rapidReopenSurvivesOldWindowAndDeathCallbacks() {
        val old = tickets.start("Clip2")
        tickets.retire(old)
        val fresh = tickets.start("Clip2")
        assertNotEquals(old, fresh)
        assertEquals(Event.CLOSE_STALE, tickets.event(old, created = true))
        assertEquals(Event.IGNORE, tickets.event(old, created = false))
        assertNull(tickets.retire(old))
        assertEquals(fresh, tickets.forClose(null))
        assertEquals(Event.ATTACH, tickets.event(fresh, created = true))
    }

    @Test fun closingClip2DoesNotCancelDeferredX3AndOnlyLatestLaunchSurvives() {
        val pending = PendingPopup<Int>()
        pending.defer("Clip2", 1)
        pending.defer("X3", 2)
        pending.cancel("Clip2")
        assertEquals(2, pending.take())
        assertNull(pending.take())
        pending.defer("X3", 3)
        pending.cancel("x3")
        assertNull(pending.take())
        pending.defer("Clip2", 4)
        pending.cancel()
        assertNull(pending.take())
    }

    @Test fun anotherCaseCannotDismissCurrentWindow() {
        val id = tickets.start("X3")
        assertNull(tickets.forClose("Clip2"))
        assertEquals(Event.ATTACH, tickets.event(id, created = true))
        assertEquals(Event.RELEASE, tickets.event(id, created = false))
        assertEquals("X3", tickets.retire(id)?.address)
        assertNull(tickets.retire(id))
    }
}
