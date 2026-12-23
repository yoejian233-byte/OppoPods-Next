package moe.chenxy.oppopods.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.nav.core.NavKey

class AppNavigationTest {
    @Test
    fun releaseContinuesFromTheTrackedPositionEvenNearTheDriverLimit() {
        val release = 0.999f
        val maxDistance = 0.5f
        val trackedOffset = predictiveBackOffset(release, maxDistance, null)
        assertEquals(trackedOffset, predictiveBackOffset(release, maxDistance, release), 0.0001f)
        val midway = predictiveBackOffset(0.9995f, maxDistance, release)
        assertTrue(midway > trackedOffset && midway < 1f)
        assertEquals(1f, predictiveBackOffset(1f, maxDistance, release), 0.0001f)
        assertEquals(0f, predictiveBackOffset(0f, maxDistance, null), 0.0001f)
    }

    @Test
    fun rapidOpenActionsFromTheSamePageOnlyPushOnce() {
        val stack = mutableListOf<NavKey>(Screen.Main)
        stack.openScreen(Screen.Main, Screen.Theme)
        stack.openScreen(Screen.Main, Screen.About)
        stack.openScreen(Screen.Main, Screen.Theme)
        assertEquals(listOf(Screen.Main, Screen.Theme), stack)

        stack.openScreen(Screen.Theme, Screen.BlurEffects)
        stack.closeScreen(Screen.Theme)
        assertEquals(listOf(Screen.Main, Screen.Theme, Screen.BlurEffects), stack)
    }

    @Test
    fun tier1ControlAndPersonalNoiseScreensOpenAndCloseCleanly() {
        val addr = "AA:BB:CC:DD:EE:FF"
        val stack = mutableListOf<NavKey>(Screen.Main)
        stack.openScreen(Screen.Main, Screen.EarControl(addr))
        stack.openScreen(Screen.Main, Screen.EarControl(addr))
        assertEquals(listOf(Screen.Main, Screen.EarControl(addr)), stack)

        stack.openScreen(Screen.EarControl(addr), Screen.PersonalNoise(addr))
        assertEquals(listOf(Screen.Main, Screen.EarControl(addr), Screen.PersonalNoise(addr)), stack)

        stack.closeScreen(Screen.PersonalNoise(addr))
        stack.closeScreen(Screen.EarControl(addr))
        assertEquals(listOf(Screen.Main), stack)
    }

    @Test
    fun rfcommDebugReturnsToDiagnosticsBeforeHome() {
        val stack = mutableListOf<NavKey>(Screen.Main)
        stack.openScreen(Screen.Main, Screen.Diagnostics)
        stack.openScreen(Screen.Diagnostics, Screen.RfcommDebug)
        assertEquals(listOf(Screen.Main, Screen.Diagnostics, Screen.RfcommDebug), stack)

        stack.closeScreen(Screen.RfcommDebug)
        assertEquals(listOf(Screen.Main, Screen.Diagnostics), stack)
        stack.closeScreen(Screen.Diagnostics)
        assertEquals(listOf(Screen.Main), stack)
    }
}
