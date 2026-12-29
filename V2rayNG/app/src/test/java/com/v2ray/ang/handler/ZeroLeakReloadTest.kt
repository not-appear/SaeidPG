package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8: zero-leak live routing updates — fail-closed Own List reload (tun kept
 * open, core restarted on the same fd) and the atomic per-app TUN rebuild (establish new tun
 * before closing the old), plus the honest Always-on VPN / Lockdown status detection.
 */
class ZeroLeakReloadTest {

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    @Test
    fun ownListAndConfigChangesUseInPlaceTunKeptReloadWhilePerAppUsesAtomicSwap() {
        assertEquals(ReloadStrategy.IN_PLACE_TUN_KEPT, ZeroLeakReload.strategyFor(ReloadChangeKind.OWN_LIST_ROUTING))
        assertEquals(ReloadStrategy.IN_PLACE_TUN_KEPT, ZeroLeakReload.strategyFor(ReloadChangeKind.CONFIG_RELOAD))
        assertEquals(ReloadStrategy.IN_PLACE_TUN_KEPT, ZeroLeakReload.strategyFor(ReloadChangeKind.AUTO_ROTATE))
        assertEquals(ReloadStrategy.ATOMIC_ESTABLISH_SWAP, ZeroLeakReload.strategyFor(ReloadChangeKind.PER_APP_PROXY))
        assertFalse(ZeroLeakReload.closesTunFd(ReloadStrategy.IN_PLACE_TUN_KEPT),
            "an in-place routing reload must never close the tun fd")
        assertTrue(ZeroLeakReload.closesTunFd(ReloadStrategy.ATOMIC_ESTABLISH_SWAP))
        assertTrue(ZeroLeakReload.requiresLiveReload(ReloadChangeKind.OWN_LIST_ROUTING, vpnConnected = true))
        assertFalse(ZeroLeakReload.requiresLiveReload(ReloadChangeKind.OWN_LIST_ROUTING, vpnConnected = false))
    }

    @Test
    fun oldInterfaceMayCloseOnlyAfterNewInterfaceReadyAndCoreRestartedOnIt() {
        assertFalse(ZeroLeakReload.mayCloseOldInterface(newInterfaceReady = false, coreRestartedOnNewInterface = false))
        assertFalse(ZeroLeakReload.mayCloseOldInterface(newInterfaceReady = true, coreRestartedOnNewInterface = false),
            "old interface must stay open until the core runs on the new one")
        assertFalse(ZeroLeakReload.mayCloseOldInterface(newInterfaceReady = false, coreRestartedOnNewInterface = true))
        assertTrue(ZeroLeakReload.mayCloseOldInterface(newInterfaceReady = true, coreRestartedOnNewInterface = true))
    }

    @Test
    fun lockdownStatusIsEvaluatedHonestlyFromWhatAndroidExposes() {
        val self = "com.saeid.saeidpg"
        assertEquals(LockdownState.ON, VpnLockdownStatus.evaluate(self, true, self))
        assertEquals(LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN, VpnLockdownStatus.evaluate(self, false, self))
        assertEquals(LockdownState.OFF, VpnLockdownStatus.evaluate("com.other.vpn", true, self))
        assertEquals(LockdownState.OFF, VpnLockdownStatus.evaluate(null, false, self))
        assertEquals(LockdownState.UNCONFIRMED, VpnLockdownStatus.evaluate(null, null, self))
        assertEquals(LockdownState.UNCONFIRMED, VpnLockdownStatus.evaluate("", true, self))
        assertTrue(LockdownState.ON.isLockdownOn)
        assertFalse(LockdownState.UNCONFIRMED.isLockdownOn)
        assertFalse(LockdownState.OFF.isLockdownOn)

        // The gentle warning is needed only while connected and without confirmed Lockdown.
        assertTrue(VpnLockdownStatus.needsPerAppRebuildWarning(connected = true, LockdownState.UNCONFIRMED))
        assertTrue(VpnLockdownStatus.needsPerAppRebuildWarning(connected = true, LockdownState.OFF))
        assertTrue(VpnLockdownStatus.needsPerAppRebuildWarning(connected = true, LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN))
        assertFalse(VpnLockdownStatus.needsPerAppRebuildWarning(connected = true, LockdownState.ON))
        assertFalse(VpnLockdownStatus.needsPerAppRebuildWarning(connected = false, LockdownState.OFF))
        assertEquals("LOCKDOWN_ON", VpnLockdownStatus.token(LockdownState.ON))
        assertEquals("LOCKDOWN_UNCONFIRMED", VpnLockdownStatus.token(LockdownState.UNCONFIRMED))
        assertEquals("always_on_vpn_app", VpnLockdownStatus.KEY_ALWAYS_ON_APP)
        assertEquals("always_on_vpn_lockdown", VpnLockdownStatus.KEY_LOCKDOWN)
        assertTrue(source("java/com/v2ray/ang/handler/VpnLockdownStatus.kt").contains("Settings.ACTION_VPN_SETTINGS"))
        assertTrue(source("java/com/v2ray/ang/ui/mobile/compose/ZeroLeakLockdown.kt").contains("VpnLockdownStatus.vpnSettingsIntent()"))
    }

    @Test
    fun ownListAndPerAppChangesAreWiredToLiveReloadInsteadOfTeardownRestart() {
        val settingsActivity = source("java/com/v2ray/ang/ui/mobile/SettingsActivity.kt")
        assertTrue(settingsActivity.contains("SettingsChangeManager.makeReloadRouting()"))
        assertFalse(settingsActivity.contains("SettingsChangeManager.makeRestartService()"),
            "Own List changes must not request a full service restart")

        val perAppViewModel = source("java/com/v2ray/ang/vm/PerAppProxyViewModel.kt")
        assertTrue(perAppViewModel.contains("SettingsChangeManager.makeReloadPerApp()"))
        assertFalse(perAppViewModel.contains("SettingsChangeManager.makeRestartService()"))

        val settingsChange = source("java/com/v2ray/ang/handler/SettingsChangeManager.kt")
        assertTrue(settingsChange.contains("MSG_STATE_RELOAD_IN_PLACE") || settingsChange.contains("makeReloadRouting"))
        assertTrue(settingsChange.contains("fun makeReloadRouting()"))
        assertTrue(settingsChange.contains("fun makeReloadPerApp()"))

        val mainActivity = source("java/com/v2ray/ang/ui/mobile/main/MainActivity.kt")
        assertTrue(mainActivity.contains("consumeReloadRouting()"))
        assertTrue(mainActivity.contains("consumeReloadPerApp()"))
        assertTrue(mainActivity.contains("LauncherManager.reloadInPlace(this)"))
        assertTrue(mainActivity.contains("VpnLockdownStatus.needsPerAppRebuildWarning"))
        assertTrue(mainActivity.contains("LauncherManager.rebuildPerAppVpn(this@MainActivity)"))

        val launcher = source("java/com/v2ray/ang/core/LauncherManager.kt")
        assertTrue(launcher.contains("MSG_STATE_RELOAD_IN_PLACE"))
        assertTrue(launcher.contains("MSG_STATE_REBUILD_VPN"))
    }

    @Test
    fun coreServiceHasAFailClosedInPlaceReloadAndAnAtomicPerAppInterfaceSwap() {
        val core = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        assertTrue(core.contains("fun reloadCoreInPlace("))
        assertTrue(core.contains("fun reloadOnNewVpnInterface("))
        assertTrue(core.contains("MSG_STATE_RELOAD_IN_PLACE ->"))
        assertTrue(core.contains("MSG_STATE_REBUILD_VPN ->"))
        // In-place reload passes the CURRENT tun interface and never closes it.
        val inPlace = core.substringAfter("fun reloadCoreInPlace(").substringBefore("fun reloadOnNewVpnInterface(")
        assertTrue(inPlace.contains("launchCore(service, currentVpnInterface, isReload = true"))
        assertFalse(inPlace.contains(".close()"), "in-place reload must never close the tun fd")
        assertTrue(inPlace.contains("coreController.stopLoop()"))
        assertTrue(inPlace.contains("currentVpnInterface"), "in-place reload reuses the current tun interface")

        val vpnService = source("java/com/v2ray/ang/service/CoreVpnService.kt")
        val rebuild = vpnService.substringAfter("override fun rebuildVpnInterfaceAtomically()").substringBefore("private fun configureNetworkSettings")
        // The new interface is established BEFORE the old descriptor is closed.
        val establishAt = rebuild.indexOf("establishFresh(")
        val oldCloseAt = rebuild.indexOf("old.close()")
        assertTrue(establishAt in 0 until oldCloseAt,
            "establish the new tun before closing the old fd (establish=$establishAt, close=$oldCloseAt)")
        assertTrue(rebuild.contains("CoreServiceManager.reloadOnNewVpnInterface(this, fresh, null)"))
        // The old configureVpnService path (full teardown) is not used by the live reload methods.
        assertTrue(vpnService.contains("override fun reloadInPlace(): Boolean"))
        assertTrue(vpnService.contains("override fun rebuildVpnInterfaceAtomically(): Boolean"))
        val reloadInPlace = vpnService.substringAfter("override fun reloadInPlace()").substringBefore("override fun rebuildVpnInterfaceAtomically")
        assertFalse(reloadInPlace.contains("mInterface.close()"))
        assertFalse(reloadInPlace.contains("establish()"))
    }

    @Test
    fun zeroLeakLockdownCardHasStatusAndOneTapVpnSettingsButton() {
        val card = source("java/com/v2ray/ang/ui/mobile/compose/ZeroLeakLockdown.kt")
        assertTrue(card.contains("VpnLockdownStatus.read(context)"))
        assertTrue(card.contains("VpnLockdownStatus.vpnSettingsIntent()"))
        val perApp = source("java/com/v2ray/ang/ui/mobile/PerAppProxyActivity.kt")
        assertTrue(perApp.contains("ZeroLeakLockdownCard()"))
    }
}
