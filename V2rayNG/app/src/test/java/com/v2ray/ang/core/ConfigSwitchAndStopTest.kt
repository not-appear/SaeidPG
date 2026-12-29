package com.v2ray.ang.core

import com.v2ray.ang.ui.mobile.main.MainStatus
import com.v2ray.ang.vm.MainViewModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg9 (4th live bug): switching config while connected from an Aether profile to
 * an Xray/Custom one (and back) must clear a stale "The Aether core is still connecting" status
 * and stop the unused Aether/Psiphon helpers; a failed in-place reload must reset isReloading,
 * report a clear reason, and stop the service so its tun closes instead of blackholing the
 * phone's internet; a manual stop must always close the tun and never block behind a reload or
 * Aether warm-up.
 */
class ConfigSwitchAndStopTest {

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
    fun switchingFromAetherToXrayOrCustomClearsStaleConnectingAndStopsUnusedHelpers() {
        val connecting = MainStatus.Connecting("The Aether core is still connecting")
        // Selecting another config while running clears the previous profile's Connecting at once.
        assertEquals(MainStatus.Connected, MainViewModel.statusAfterConfigSwitch(connecting, running = true))
        // The daemon's MSG_STATE_RUNNING at the end of a reload into a non-Aether config clears it too.
        assertEquals(
            MainStatus.Connected,
            MainViewModel.runningStatus(connecting, wasRunning = true, running = true, clearTestingText = false),
        )
        // Not running: the selection itself does not change a Disconnected screen.
        assertEquals(MainStatus.Disconnected, MainViewModel.statusAfterConfigSwitch(MainStatus.Disconnected, running = false))

        val viewModel = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(viewModel.contains("status = statusAfterConfigSwitch(state.status, state.isRunning)"))

        val core = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        val launch = core.substringAfter("private fun launchCoreWithPsiphon(").substringBefore("private fun refuseAether(")
        assertTrue(launch.contains("cancelAetherWarmUp()"), "the old Aether warm-up job is cancelled")
        assertTrue(launch.contains("AetherCoreManager.stop()"), "the old Aether core is stopped")
        assertTrue(launch.contains("PsiphonChainManager.stop()") || core.substringAfter("fun launchCore(").contains("PsiphonChainManager.stop()"))
        // Order matters: warm-up cancelled and old Aether core stopped before the new core starts.
        val cancelAt = launch.indexOf("cancelAetherWarmUp()")
        val stopAt = launch.indexOf("AetherCoreManager.stop()")
        val startAt = launch.indexOf("launchNativeCore(")
        assertTrue(cancelAt in 0 until stopAt, "cancel warm-up before stopping the Aether core")
        assertTrue(stopAt in 0 until startAt, "stop the old Aether core before starting the new one")
        // Reload into a config without an Aether core reports RUNNING so the Connecting status ends.
        val native = core.substringAfter("private fun launchNativeCore(").substringBefore("private fun announceAetherWarmUp(")
        assertTrue(native.contains("announceAetherWarmUp(service, guid, isReload)"))
        assertTrue(native.contains("MSG_STATE_START_SUCCESS"))
        assertTrue(native.contains("MSG_STATE_RUNNING"), "reload to a non-Aether config clears stale Connecting")
        // The psiphon branch: a config without the chain stops a leftover Psiphon client.
        val launchCore = core.substringAfter("private fun launchCore(").substringBefore("private fun launchCoreWithPsiphon(")
        assertTrue(launchCore.contains("PsiphonChainManager.stop()"))
        // A config whose aetherPsiphon is not set is never an active general Psiphon chain (AETHER is not eligible).
        val aether = com.v2ray.ang.dto.entities.ProfileItem.create(com.v2ray.ang.enums.EConfigType.AETHER)
        assertFalse(PsiphonChain.isActive(aether.copy(psiphonChainEnabled = true, aetherPsiphon = null)))
    }

    @Test
    fun failedInPlaceReloadResetsIsReloadingReportsReasonAndStopsServiceToCloseTun() {
        assertEquals(ReloadOutcome.STOP_SERVICE, ReloadOutcome.of(coreRunning = false, stoppedMeanwhile = false))
        assertEquals(ReloadOutcome.KEEP_RUNNING, ReloadOutcome.of(coreRunning = true, stoppedMeanwhile = false))
        assertEquals(ReloadOutcome.RELEASE_CORES, ReloadOutcome.of(coreRunning = false, stoppedMeanwhile = true))

        val connecting = MainStatus.Connecting("The Aether core is still connecting")
        // A failure signal (or stop) ends the stale Connecting status on the screen.
        assertEquals(MainStatus.Disconnected, MainViewModel.runningStatus(connecting, wasRunning = true, running = false, clearTestingText = false))
        assertEquals(MainStatus.Disconnected, MainViewModel.runningStatus(connecting, wasRunning = true, running = false, clearTestingText = true))

        val core = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        val inPlace = core.substringAfter("fun reloadCoreInPlace(").substringBefore("fun reloadOnNewVpnInterface(")
        assertTrue(inPlace.contains("catch (e: Exception)"))
        assertTrue(inPlace.contains("userFacingReason(service, e)"), "the failure carries a sanitized reason")
        assertTrue(inPlace.contains("finally"))
        assertTrue(inPlace.contains("isReloading = false"), "isReloading is always reset in finally")
        assertTrue(inPlace.contains("ReloadOutcome.of(coreRunning = isRunning(), stoppedMeanwhile = networkMonitor == null)"))
        assertTrue(inPlace.contains("stopServiceAfterFailedReload(monitor)"), "a failed reload stops the service, closing the tun")
        assertEquals(
            1,
            Regex("""isReloading = false""").findAll(inPlace).count(),
            "isReloading reset lives in the finally block",
        )
        val rebuild = core.substringAfter("fun reloadOnNewVpnInterface(").substringBefore("private fun reloadCore(")
        assertTrue(rebuild.contains("ReloadOutcome.of(coreRunning = isRunning(), stoppedMeanwhile = networkMonitor == null)"))
        assertTrue(rebuild.contains("stopServiceAfterFailedReload(monitor)"))

        val viewModel = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        val failure = viewModel.substringAfter("is MainServiceEvent.StateStartFailure ->").substringBefore("is MainServiceEvent.StateConnecting ->")
        assertTrue(failure.contains("toastError(reason)"))
        assertTrue(failure.contains("updateRunningState(false)"))
    }

    @Test
    fun manualStopClosesTunAndNeverBlocksBehindReloadOrAetherWarmUp() {
        val core = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        val stopCore = core.substringAfter("fun stopCoreLoop():").substringBefore("private fun startNetworkMonitor(")
        assertTrue(stopCore.contains("cancelAetherWarmUp()"))
        assertTrue(stopCore.contains("AetherCoreManager.stop()"))
        assertTrue(stopCore.contains("PsiphonChainManager.stop()"))
        assertTrue(stopCore.contains("coreController.stopLoop()"))
        assertTrue(stopCore.contains("MSG_STATE_STOP_SUCCESS"), "the main screen always receives the stop signal")
        assertTrue(stopCore.contains("runCatching"), "each teardown step is isolated so one failure cannot skip the tun close")
        assertFalse(stopCore.contains("reloadLock"), "a manual stop never waits behind an in-place reload")
        assertFalse(stopCore.contains("cancelAndJoin"), "a stop cancels the Aether warm-up without joining it")
        assertFalse(stopCore.contains("aetherWarmUpJob?.join"))
        val cancel = core.substringAfter("private fun cancelAetherWarmUp()").substringBefore("private fun onAetherExit(")
        assertFalse(cancel.contains("join"), "cancelAetherWarmUp only cancels")

        val vpn = source("java/com/v2ray/ang/service/CoreVpnService.kt")
        val stopAll = vpn.substringAfter("private fun stopAllService(").substringBefore("fun tryLockStart(")
        assertTrue(stopAll.contains("isRunning = false"))
        assertTrue(stopAll.contains("closeVpnInterface("), "the tun fd is always closed on teardown")
        assertTrue(stopAll.contains("CoreServiceManager.stopCoreLoop()"))
        assertTrue(stopAll.contains("stopSelf()"))
        assertTrue(stopAll.contains("runCatching"), "a failed teardown step cannot skip closing the tun")
        val destroy = vpn.substringAfter("override fun onDestroy()").substringBefore("private fun closeVpnInterface(")
        assertTrue(destroy.contains("closeVpnInterface(\"onDestroy\")"), "destroy always closes a possibly still-open tun")
        val helper = vpn.substringAfter("private fun closeVpnInterface(").substringBefore("private fun configurePlatformFeatures")
        assertTrue(helper.contains("interfaceClosed"), "closing twice is guarded")
        // The only direct close of the tun descriptor is inside the guarded helper.
        assertEquals(1, Regex("""(?m)^\s*mInterface\.close\(\)""").findAll(vpn).count())
        // reloadInPlace still never closes the tun itself.
        val reloadInPlace = vpn.substringAfter("override fun reloadInPlace()").substringBefore("override fun rebuildVpnInterfaceAtomically")
        assertFalse(reloadInPlace.contains("mInterface.close()"))
    }
}
