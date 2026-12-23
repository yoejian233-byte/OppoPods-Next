package moe.chenxy.oppopods.hook

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 动态资源定位与容错回退单元测试。
 */
class HookResourceResolverTest {

    @Test
    fun resolveByLookupUsesDynamicIdWhenNonZero() {
        val id = HookResourceResolver.resolveByLookup(fallbackId = 0x7f110001) { 0x7f110099 }
        assertEquals(0x7f110099, id)
    }

    @Test
    fun resolveByLookupFallsBackWhenZeroOrThrows() {
        val zeroId = HookResourceResolver.resolveByLookup(fallbackId = 0x7f110002) { 0 }
        assertEquals(0x7f110002, zeroId)

        val errId = HookResourceResolver.resolveByLookup(fallbackId = 0x7f110003) {
            error("Resources lookup unavailable")
        }
        assertEquals(0x7f110003, errId)
    }

    @Test
    fun resolveIdentifierFallsBackWhenResourcesNull() {
        val fallback = 0x7f080042
        val resolved = HookResourceResolver.resolveIdentifier(
            resources = null,
            name = "cycle_anc",
            defType = "string",
            fallbackId = fallback,
        )
        assertEquals(fallback, resolved)
    }
}
