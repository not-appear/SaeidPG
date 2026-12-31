package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg12: Network Memory — the config that last connected cleanly on each network type (Wi-Fi vs
 * Mobile). Tested here: the stored format, the Wi-Fi/Mobile/Ethernet isolation, and that the hint never stands in
 * for a selection of its own.
 */
class NetworkMemoryTest {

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
    fun anEntryRoundTripsThroughItsStoredForm() {
        val entry = NetworkMemoryEntry("guid-1", "Aether · DE", "AETHER", 1_797_000_000_000L)
        val raw = NetworkMemory.encode(entry)
        assertEquals(entry, NetworkMemory.parse(raw))
        // Remarks with quotes and Persian text survive too.
        val persian = NetworkMemoryEntry("g2", "کانفیگ \"تست\"", "VLESS · REALITY", 42L)
        assertEquals(persian, NetworkMemory.parse(NetworkMemory.encode(persian)))
        assertNull(NetworkMemory.parse(null))
        assertNull(NetworkMemory.parse(""))
        assertNull(NetworkMemory.parse("not json"))
        assertNull(NetworkMemory.parse("{}"), "no guid means no memory")
        assertNull(NetworkMemory.parse("""{"guid":"","remarks":"x"}"""))
        val minimal = NetworkMemory.parse("""{"guid":"only-guid"}""")
        assertNotNull(minimal)
        assertEquals("only-guid", minimal!!.guid)
        assertEquals("", minimal.remarks)
        assertEquals(0L, minimal.atMillis)
    }

    @Test
    fun eachNetworkTypeHasItsOwnMemoryKey() {
        val keys = NetworkKind.entries.map { NetworkMemory.storeKey(it) }
        assertEquals(keys.size, keys.toSet().size, "every network type keeps its own memory")
        keys.forEach { assertTrue(it.startsWith(AppConfig.PREF_NETWORK_MEMORY_PREFIX)) }
        assertEquals("pref_network_memory_wifi", NetworkMemory.storeKey(NetworkKind.WIFI))
        assertEquals("pref_network_memory_mobile", NetworkMemory.storeKey(NetworkKind.MOBILE))
        // The APK's key never collides with the smart-select winner keys.
        assertFalse(NetworkMemory.storeKey(NetworkKind.WIFI).startsWith(AppConfig.PREF_SMART_WINNER_PREFIX))
        assertEquals(NetworkKind.WIFI, NetworkKind.fromKey("wifi"))
        assertEquals(NetworkKind.MOBILE, NetworkKind.fromKey("mobile"))
        assertNull(NetworkKind.fromKey("unknown"))
    }

    @Test
    fun theTransportMapsToWifiMobileEthernetOrOther() {
        assertEquals(NetworkKind.WIFI, NetworkMemory.kindOf(wifi = true, cellular = false, ethernet = false))
        assertEquals(NetworkKind.MOBILE, NetworkMemory.kindOf(wifi = false, cellular = true, ethernet = false))
        assertEquals(NetworkKind.ETHERNET, NetworkMemory.kindOf(wifi = false, cellular = false, ethernet = true))
        assertEquals(NetworkKind.OTHER, NetworkMemory.kindOf(wifi = false, cellular = false, ethernet = false))
        // A VPN running over Wi-Fi reports Wi-Fi as well; Wi-Fi wins, so the VPN transport never turns it into "other".
        assertEquals(NetworkKind.WIFI, NetworkMemory.kindOf(wifi = true, cellular = true, ethernet = false))
    }

    @Test
    fun theHintOnlyShowsAnotherConfigAndNeverWhenOff() {
        val entry = NetworkMemoryEntry("guid-wifi", "Wi-Fi config", "VLESS · TLS", 10L)
        // The remembered config is not the selected one → a hint, not a switch.
        val hint = NetworkMemory.hint(NetworkKind.WIFI, entry, selectedGuid = "guid-other", enabled = true)
        assertNotNull(hint)
        assertEquals(NetworkKind.WIFI, hint!!.kind)
        assertEquals("guid-wifi", hint.entry.guid)
        // The remembered config is already selected → nothing to hint.
        assertNull(NetworkMemory.hint(NetworkKind.WIFI, entry, selectedGuid = "guid-wifi", enabled = true))
        // Nothing selected at all → still a hint.
        assertNotNull(NetworkMemory.hint(NetworkKind.WIFI, entry, selectedGuid = null, enabled = true))
        // No memory for this network type → nothing.
        assertNull(NetworkMemory.hint(NetworkKind.MOBILE, null, selectedGuid = "guid-other", enabled = true))
        // The settings switch turns it off.
        assertNull(NetworkMemory.hint(NetworkKind.WIFI, entry, selectedGuid = "guid-other", enabled = false))
        // Every network type has a hint line of its own.
        assertNotEquals(NetworkMemory.hintMessageRes(NetworkKind.WIFI), NetworkMemory.hintMessageRes(NetworkKind.MOBILE))
    }

    @Test
    fun theModeNamesTheProtocolAndItsSecurity() {
        val vless = ProfileItem(configType = EConfigType.VLESS).apply {
            security = "reality"
        }
        assertEquals("VLESS · REALITY", NetworkMemory.modeOf(vless))
        val vmess = ProfileItem(configType = EConfigType.VMESS).apply {
            security = "none"
        }
        assertEquals("VMESS", NetworkMemory.modeOf(vmess))
        val aether = ProfileItem(configType = EConfigType.AETHER)
        assertEquals("AETHER", NetworkMemory.modeOf(aether))
    }

    @Test
    fun theNetworkTypeIsReadFromConnectivityManagerTransportAloneWithoutSsid() {
        val src = source("java/com/v2ray/ang/handler/NetworkMemory.kt")
        // Transport capabilities only — the SSID (which would need a location permission) is never read.
        assertTrue(src.contains("TRANSPORT_WIFI"))
        assertTrue(src.contains("TRANSPORT_CELLULAR"))
        assertFalse(src.contains("WifiManager"))
        assertFalse(src.contains("connectionInfo"))
        assertFalse(src.contains("ACCESS_FINE_LOCATION"))
        assertFalse(src.contains("ACCESS_COARSE_LOCATION"))
        // Recording is tied to the service's clean start, and the selection itself is never changed from here.
        val vm = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(vm.contains("MainServiceEvent.StateStartSuccess"))
        assertTrue(vm.contains("rememberNetworkMemory()"))
        assertTrue(vm.contains("networkMemoryHintFor"))
        val memory = src.substringAfter("object NetworkMemoryStore")
        assertFalse(memory.contains("updateSelectedGuid"), "network memory must never switch the selected config")
        assertFalse(memory.contains("setSelectServer"))
    }
}
