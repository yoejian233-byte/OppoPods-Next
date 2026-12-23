package moe.chenxy.oppopods.hook

import moe.chenxy.oppopods.hook.popup.PopupFallback
import org.junit.Assert.*
import org.junit.Test

class HyperCompatibilityTest {
    private class Host {
        fun changed(device: String, from: Int, to: Int) = Unit
        fun changed(device: String, from: Long, to: Long) = Unit
        fun onProfileServiceStateChanged(profile: String, state: Int) = Unit
        companion object { @JvmStatic fun wrong() = Unit }
    }

    @Test fun supportedBranches() {
        for (maker in listOf("Xiaomi", "REDMI", "POCO")) {
            assertEquals(3, HyperCompatibility.supportedMajor(maker, 35, "OS3.0.10.0.VMICNXM"))
            assertEquals(3, HyperCompatibility.supportedMajor(maker, 36, "OS3.0.307.0.WOCCNXM", "OS3.1"))
            assertEquals(4, HyperCompatibility.supportedMajor(maker, 37, "OS4.0.5.0.XOCCNXM"))
        }
    }

    @Test fun unknownConflictingOrUnrelatedSystemsStayUntouched() {
        for (v in listOf("", "3", "V14.0", "OS2.0", "OS30.0", "OS5.0", "fooOS3.0", "OS4beta")) {
            assertNull(HyperCompatibility.supportedMajor("Xiaomi", 36, v))
        }
        assertNull(HyperCompatibility.supportedMajor("Xiaomi", 36, "OS3.0", "OS4.0"))
        assertNull(HyperCompatibility.supportedMajor("Other", 36, "OS3.0"))
        assertNull(HyperCompatibility.supportedMajor("Xiaomi", 34, "OS3.0"))
    }

    @Test fun legacyControlRowsRequireKnownLayout() {
        val generic = setOf("audio_ring_card", "audio_ringing_view", "audio_effect_card", "audio_effect_view")
        assertTrue(HyperCompatibility.needsLegacyControls(emptySet()))
        assertTrue(HyperCompatibility.needsLegacyControls(generic))
        for (id in generic) assertFalse(HyperCompatibility.needsLegacyControls(generic - id))
        assertFalse(HyperCompatibility.needsLegacyControls(generic + "mi_audio_ring_card"))
        assertFalse(HyperCompatibility.needsLegacyControls(setOf("mi_audio_effect_card")))
    }

    @Test fun selectsExactOverload() {
        val method = HyperCompatibility.exactInstance(Host::class.java, "changed", Void.TYPE,
            String::class.java, Integer.TYPE, Integer.TYPE)
        assertEquals(Integer.TYPE, method.parameterTypes[1])
        assertTrue(runCatching { HyperCompatibility.exactInstance(Host::class.java, "changed",
            Integer.TYPE, String::class.java, Integer.TYPE, Integer.TYPE) }.isFailure)
        assertTrue(runCatching { HyperCompatibility.exactInstance(Host::class.java, "wrong", Void.TYPE) }.isFailure)
        assertTrue(runCatching { HyperCompatibility.profileCallback(Host::class.java) }.isFailure)
    }

    @Test fun acceptsOnlyKnownMiLinkBindSignatures() {
        val prefix = listOf("com.miui.circulate.api.service.CirculateDeviceInfo",
            "java.lang.String", "java.lang.String", "boolean")
        val old = prefix + listOf("com.miui.circulate.world.base.g",
            "com.miui.circulate.world.ringfind.RingFindDeviceManager")
        val modern = prefix + listOf("com.miui.circulate.world.base.h", "rf.g")
        assertTrue(HyperCompatibility.bleBind("e", old))
        assertTrue(HyperCompatibility.bleBind("b", old))
        assertTrue(HyperCompatibility.bleBind("h", modern))
        val global = prefix + listOf(modern[4], old[5])
        val lite = prefix + listOf("M4.e", old[5])
        assertTrue(HyperCompatibility.bleBind("e", global))
        assertTrue(HyperCompatibility.bleBind("d", lite))
        assertTrue(HyperCompatibility.liteBind("d", lite))
        assertTrue(HyperCompatibility.liteBind("e", old))
        assertFalse(HyperCompatibility.liteBind("e", global))
        assertFalse(HyperCompatibility.liteBind("b", old))
        assertFalse(HyperCompatibility.bleBind("b", global))
        assertFalse(HyperCompatibility.bleBind("d", global))
        assertFalse(HyperCompatibility.bleBind("e", lite))
        assertFalse(HyperCompatibility.bleBind("h", old))
        assertFalse(HyperCompatibility.bleBind("h", modern.reversed()))
        assertFalse(HyperCompatibility.bleBind("h", modern.dropLast(1)))
    }

    @Test fun invalidReplacementsFailBeforeReturningToTheHost() {
        assertTrue(HyperCompatibility.acceptsResult(Integer.TYPE, 1))
        assertTrue(HyperCompatibility.acceptsResult(String::class.java, null))
        assertTrue(HyperCompatibility.acceptsResult(Void.TYPE, null))
        assertFalse(HyperCompatibility.acceptsResult(Integer.TYPE, null))
        assertFalse(HyperCompatibility.acceptsResult(Integer.TYPE, true))
        assertFalse(HyperCompatibility.acceptsResult(String::class.java, 1))
        assertFalse(HyperCompatibility.acceptsResult(Void.TYPE, 0))
    }

    @Test fun faultsAreIsolatedAndOriginalValueIsPreserved() {
        var attempts = 0
        val reports = mutableListOf<Boolean>()
        val guard = HookGuard { _, paused -> reports.add(paused) }
        repeat(5) {
            assertEquals(123, guard.run(123) { attempts++; throw NoClassDefFoundError() })
        }
        assertEquals(listOf(false, false, true), reports)
        assertTrue(guard.paused)
        assertEquals(3, attempts)
        assertEquals(5, HookGuard { _, _ -> fail() }.run(123) { 5 })
    }

    @Test fun successfulCallbackResetsFaults() {
        val guard = HookGuard { _, _ -> }
        repeat(3) {
            repeat(2) { guard.run(Unit) { error("fault") } }
            guard.run(Unit) {}
        }
        assertFalse(guard.paused)
    }

    @Test fun fallbackRejectsStaleClosedOrSupersededRequests() {
        val request = PopupFallback()
        assertFalse(request.accept(1, false, true, false, true))
        assertFalse(request.accept(1, true, false, false, true))
        assertFalse(request.accept(1, true, true, true, true))
        assertFalse(request.accept(1, true, true, false, false))
        assertFalse(request.accept(-1, true, true, false, true))
        assertFalse(request.accept(3001, true, true, false, true))
        assertTrue(request.accept(123, true, true, false, true))
        assertFalse(request.accept(125, true, true, false, true))
    }
}
