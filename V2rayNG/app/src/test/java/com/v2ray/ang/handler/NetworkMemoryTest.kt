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

    // ---------- Spg13: the Network Memory history ----------

    private fun historyEntry(
        guid: String,
        kind: NetworkKind = NetworkKind.WIFI,
        remarks: String = "Config $guid",
        configType: String = "VLESS",
        at: Long = 1_000L,
    ) = NetworkMemoryHistoryEntry(guid, remarks, configType, kind, at)

    @Test
    fun aHistoryEntryRoundTripsThroughItsStoredForm() {
        val entry = NetworkMemoryHistoryEntry("guid-1", "کانفیگ \"تست\" · DE", "VLESS", NetworkKind.MOBILE, 1_797_000_000_000L)
        assertEquals(entry, NetworkMemory.parseHistoryEntry(NetworkMemory.encodeHistoryEntry(entry)))
        // The whole list keeps its order and survives a round trip.
        val list = listOf(entry, historyEntry("g2", NetworkKind.WIFI, "Aether DE", "AETHER", 5L))
        assertEquals(list, NetworkMemory.parseHistory(NetworkMemory.encodeHistory(list)))
        // Malformed rows are skipped instead of breaking the whole history.
        val raw = """[{"guid":"ok","remarks":"x","configType":"VMESS","networkKind":"ethernet","timestampMs":7},42,{"guid":""},{"guid":"bad-kind","networkKind":"bluetooth"},{"guid":"ok2","networkKind":"other"}]"""
        val parsed = NetworkMemory.parseHistory(raw)
        assertEquals(listOf("ok", "ok2"), parsed.map { it.guid })
        assertEquals(NetworkKind.ETHERNET, parsed[0].networkKind)
        assertEquals(7L, parsed[0].timestampMs)
        assertEquals(0L, parsed[1].timestampMs)
        assertEquals("", parsed[1].configType)
        // Nothing stored, not a list, or unusable text reads as an empty history.
        assertTrue(NetworkMemory.parseHistory(null).isEmpty())
        assertTrue(NetworkMemory.parseHistory("").isEmpty())
        assertTrue(NetworkMemory.parseHistory("not json").isEmpty())
        assertTrue(NetworkMemory.parseHistory("""{"guid":"x"}""").isEmpty())
        assertNull(NetworkMemory.parseHistoryEntry(null))
        assertNull(NetworkMemory.parseHistoryEntry("""{"remarks":"no guid","networkKind":"wifi"}"""))
        assertNull(NetworkMemory.parseHistoryEntry("""{"guid":"g","networkKind":"nope"}"""))
        assertTrue(NetworkMemory.parseHistory(NetworkMemory.encodeHistory(emptyList())).isEmpty())
    }

    @Test
    fun aRecordedConnectionGoesToTheTopAndUpdatesInsteadOfDuplicating() {
        val first = historyEntry("a", NetworkKind.WIFI, at = 1L)
        val afterFirst = NetworkMemory.recordHistory(emptyList(), first)
        assertEquals(listOf(first), afterFirst)
        // Newest first.
        val second = historyEntry("b", NetworkKind.MOBILE, at = 2L)
        val afterSecond = NetworkMemory.recordHistory(afterFirst, second)
        assertEquals(listOf("b", "a"), afterSecond.map { it.guid })
        // The same config on the same network type again is not a second record: it is updated and kept on top.
        val again = historyEntry("a", NetworkKind.WIFI, remarks = "renamed", configType = "TROJAN", at = 3L)
        val afterAgain = NetworkMemory.recordHistory(afterSecond, again)
        assertEquals(listOf(again, second), afterAgain)
        assertEquals(2, afterAgain.size)
        // An older record lifted to the top leaves no duplicate behind it.
        val top = historyEntry("c", NetworkKind.WIFI, at = 4L)
        val three = NetworkMemory.recordHistory(afterAgain, top)
        assertEquals(listOf("c", "a", "b"), three.map { it.guid })
        val lifted = historyEntry("b", NetworkKind.MOBILE, remarks = "back again", at = 5L)
        assertEquals(listOf(lifted, top, again), NetworkMemory.recordHistory(three, lifted))
        // The same config on another network type is its own record.
        val otherKind = historyEntry("a", NetworkKind.MOBILE, at = 6L)
        val bothKinds = NetworkMemory.recordHistory(afterAgain, otherKind)
        assertEquals(listOf(otherKind, again, second), bothKinds)
        assertEquals(3, bothKinds.size)
    }

    @Test
    fun theHistoryKeepsAtMostFiftyNewestConnections() {
        var history = emptyList<NetworkMemoryHistoryEntry>()
        for (i in 1..60) {
            history = NetworkMemory.recordHistory(history, historyEntry("g$i", NetworkKind.WIFI, at = i.toLong()))
        }
        assertEquals(NetworkMemory.HISTORY_LIMIT, history.size)
        assertEquals(50, history.size)
        // 60 down to 11: the ten oldest fell off.
        assertEquals("g60", history.first().guid)
        assertEquals("g11", history.last().guid)
        assertTrue(history.none { it.guid in setOf("g1", "g5", "g10") })
        // A smaller limit is honoured too (and zero keeps nothing).
        val small = (1..10).fold(emptyList<NetworkMemoryHistoryEntry>()) { acc, i ->
            NetworkMemory.recordHistory(acc, historyEntry("s$i", NetworkKind.MOBILE, at = i.toLong()), limit = 3)
        }
        assertEquals(listOf("s10", "s9", "s8"), small.map { it.guid })
        assertTrue(NetworkMemory.recordHistory(listOf(historyEntry("x")), historyEntry("y"), limit = 0).isEmpty())
        // A parsed history is capped too, even if more rows were written into storage.
        val over = (1..70).map { historyEntry("p$it") }
        assertEquals(50, NetworkMemory.parseHistory(NetworkMemory.encodeHistory(over)).size)
    }

    @Test
    fun theHistoryIsFilteredByNetworkType() {
        val list = listOf(
            historyEntry("w1", NetworkKind.WIFI),
            historyEntry("m1", NetworkKind.MOBILE),
            historyEntry("w2", NetworkKind.WIFI),
            historyEntry("e1", NetworkKind.ETHERNET),
            historyEntry("o1", NetworkKind.OTHER),
        )
        assertEquals(list, NetworkMemory.filterHistory(list, null))
        assertEquals(listOf("w1", "w2"), NetworkMemory.filterHistory(list, NetworkKind.WIFI).map { it.guid })
        assertEquals(listOf("m1"), NetworkMemory.filterHistory(list, NetworkKind.MOBILE).map { it.guid })
        assertEquals(listOf("e1"), NetworkMemory.filterHistory(list, NetworkKind.ETHERNET).map { it.guid })
        assertEquals(listOf("o1"), NetworkMemory.filterHistory(list, NetworkKind.OTHER).map { it.guid })
        assertTrue(NetworkMemory.filterHistory(emptyList(), NetworkKind.WIFI).isEmpty())
        // Every network type has a label of its own and the filter list covers them all.
        val labels = NetworkKind.entries.map { NetworkMemory.kindLabelRes(it) }
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun aHistoryRecordGetsAShortRelativeAge() {
        val now = 1_800_000_000_000L
        assertEquals(NetworkMemoryAge.JustNow, NetworkMemory.ageOf(now - 5_000L, now))
        assertEquals(NetworkMemoryAge.JustNow, NetworkMemory.ageOf(now, now))
        // A clock a little ahead (future timestamp) still reads as just now, never negative.
        assertEquals(NetworkMemoryAge.JustNow, NetworkMemory.ageOf(now + 30_000L, now))
        assertEquals(NetworkMemoryAge.Minutes(1), NetworkMemory.ageOf(now - 60_000L, now))
        assertEquals(NetworkMemoryAge.Minutes(59), NetworkMemory.ageOf(now - 59 * 60_000L, now))
        assertEquals(NetworkMemoryAge.Hours(1), NetworkMemory.ageOf(now - 3_600_000L, now))
        assertEquals(NetworkMemoryAge.Hours(23), NetworkMemory.ageOf(now - 23 * 3_600_000L, now))
        assertEquals(NetworkMemoryAge.Days(1), NetworkMemory.ageOf(now - 86_400_000L, now))
        assertEquals(NetworkMemoryAge.Days(6), NetworkMemory.ageOf(now - 6 * 86_400_000L, now))
        val weekOld = now - 7 * 86_400_000L
        assertEquals(NetworkMemoryAge.Older(weekOld), NetworkMemory.ageOf(weekOld, now))
        // An unknown timestamp (0) falls back to the short date, not "56 years ago".
        assertEquals(NetworkMemoryAge.Older(0L), NetworkMemory.ageOf(0L, now))
    }

    @Test
    fun theHistoryStoreKeepsItsOwnKeySeparateFromThePerTypeMemoriesAndIsWiredToCleanStarts() {
        val historyKey = AppConfig.PREF_NETWORK_MEMORY_HISTORY
        assertEquals("pref_network_memory_history", historyKey)
        NetworkKind.entries.forEach { kind ->
            assertNotEquals(NetworkMemory.storeKey(kind), historyKey, "history never overwrites a per-type memory")
        }
        val src = source("java/com/v2ray/ang/handler/NetworkMemory.kt")
        val store = src.substringAfter("object NetworkMemoryStore")
        assertTrue(store.contains("fun getHistory(filter: NetworkKind? = null)"))
        assertTrue(store.contains("fun clearHistory()"))
        assertTrue(store.contains("AppConfig.PREF_NETWORK_MEMORY_HISTORY"))
        assertTrue(store.contains("NetworkMemory.recordHistory(history(), entry)"))
        // The existing per-type memory and hint are untouched.
        assertTrue(store.contains("NetworkMemory.storeKey(kind)"))
        assertTrue(store.contains("fun hintFor("))
        // A clean start still records the memory, now also with the protocol into the history.
        val vm = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(vm.contains("rememberNetworkMemory()"))
        assertTrue(vm.contains("profile.configType.name"))
        assertTrue(vm.contains("networkHistoryFor()"))
        assertTrue(vm.contains("MainAction.ClearNetworkMemoryHistory -> clearNetworkMemoryHistory()"))
        assertTrue(vm.contains("NetworkMemoryStore.clearHistory()"))
    }

    @Test
    fun theClockButtonAndHistoryDialogAreWiredToTheMainScreen() {
        val bar = source("java/com/v2ray/ang/ui/mobile/main/component/ActiveConfigBar.kt")
        // The clock button sits beside the "Last worked on …" chip, the chip keeps its room and the selection hint works as before.
        assertTrue(bar.contains("ic_history_24dp"))
        assertTrue(bar.contains("onOpenHistory"))
        assertTrue(bar.contains("historyCount"))
        assertTrue(bar.contains("onPickMemoryHint(memoryHint.entry.guid)"))
        assertTrue(bar.contains("weight(1f, fill = false)"))
        assertTrue(bar.contains("TextOverflow.Ellipsis"))
        // The dialog: filter chips for all / every network type, record rows, removed label, and a confirmed clear.
        val dialog = source("java/com/v2ray/ang/ui/mobile/compose/NetworkHistoryDialog.kt")
        assertTrue(dialog.contains("FilterChip("))
        assertTrue(dialog.contains("NetworkMemory.kindLabelRes(kind)"))
        assertTrue(dialog.contains("NetworkMemory.filterHistory") || dialog.contains("it.entry.networkKind == filter"))
        assertTrue(dialog.contains("ConfirmDialog("))
        assertTrue(dialog.contains("network_history_removed"))
        assertTrue(dialog.contains("NetworkMemory.ageOf("))
        assertTrue(dialog.contains("item.available") || dialog.contains("val enabled = item.available"))
        // A removed config's row is not clickable; a valid one only reports the guid to select.
        assertTrue(dialog.contains(".then("))
        assertTrue(dialog.contains("onSelect(entry.guid)"))
        // The history never connects or disconnects the VPN by itself.
        assertFalse(dialog.contains("ToggleService"))
        assertFalse(dialog.contains("RestartService"))
        assertFalse(dialog.contains("startService"))
        // SaeidPG 2.4.9-Spg17: the optional «Show Wi-Fi name» reveal is only a callback — the dialog itself never
        // reads Location or the SSID (all of that lives in NetworkNameStore, guarded by permission + Location ON).
        assertFalse(dialog.contains("ACCESS_FINE_LOCATION"))
        assertFalse(dialog.contains("WifiManager"))
        assertFalse(dialog.contains("ContextCompat"))
        assertTrue(dialog.contains("onRequestWifiName"))
        assertTrue(dialog.contains("network_history_show_wifi_name"))
        assertTrue(dialog.contains("NetworkName.label("))
        // The main screen opens the dialog from the clock button and clears it through an action.
        val screen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        assertTrue(screen.contains("NetworkHistoryDialog("))
        assertTrue(screen.contains("historyCount = uiState.networkHistory.size"))
        assertTrue(screen.contains("onOpenHistory = { showNetworkHistory = true }"))
        assertTrue(screen.contains("MainAction.ClearNetworkMemoryHistory"))
        assertTrue(screen.contains("onAction(MainAction.SelectServer(guid))"))
        // The contract carries the history rows and the clear action.
        val contract = source("java/com/v2ray/ang/ui/mobile/main/MainContract.kt")
        assertTrue(contract.contains("val networkHistory: List<NetworkHistoryItem> = emptyList()"))
        assertTrue(contract.contains("data object ClearNetworkMemoryHistory : MainAction"))
        assertTrue(contract.contains("data class NetworkHistoryItem("))
    }

    // ---------- Spg15: VPN-only active network, history seed, filter chips ----------

    @Test
    fun aVpnOnlyActiveNetworkFallsBackToTheRealTransportOfTheOtherNetworks() {
        // The active network is the tunnel itself: its capabilities name only TRANSPORT_VPN.
        val vpnOnly = NetworkTransport(vpn = true, internet = true)
        val cellular = NetworkTransport(cellular = true, internet = true, validated = true)
        val wifi = NetworkTransport(wifi = true, internet = true, validated = true)
        assertEquals(NetworkKind.MOBILE, NetworkMemory.kindOfTransport(vpnOnly, listOf(cellular)))
        assertEquals(NetworkKind.WIFI, NetworkMemory.kindOfTransport(vpnOnly, listOf(cellular, wifi)))
        // A network without internet, or without any real transport, or another VPN, is never the answer.
        val noInternet = NetworkTransport(cellular = true, internet = false, validated = true)
        val empty = NetworkTransport(internet = true, validated = true)
        val otherVpn = NetworkTransport(cellular = true, vpn = true, internet = true, validated = true)
        assertEquals(NetworkKind.OTHER, NetworkMemory.kindOfTransport(vpnOnly, listOf(noInternet, empty, otherVpn)))
        // Validated networks are preferred; when none is validated, the remaining ones still answer.
        val staleWifi = NetworkTransport(wifi = true, internet = true, validated = false)
        assertEquals(NetworkKind.MOBILE, NetworkMemory.kindOfTransport(vpnOnly, listOf(staleWifi, cellular)))
        assertEquals(NetworkKind.WIFI, NetworkMemory.kindOfTransport(vpnOnly, listOf(staleWifi)))
        // No active network at all (a switch moment) uses the same fallback.
        assertEquals(NetworkKind.MOBILE, NetworkMemory.kindOfTransport(null, listOf(cellular)))
        // An active network that names a real transport needs no fallback, exactly as before.
        assertEquals(NetworkKind.MOBILE, NetworkMemory.kindOfTransport(cellular, listOf(wifi)))
        assertEquals(NetworkKind.WIFI, NetworkMemory.kindOfTransport(wifi, emptyList()))
        assertEquals(NetworkKind.ETHERNET, NetworkMemory.kindOfTransport(NetworkTransport(ethernet = true)))
        assertEquals(NetworkKind.OTHER, NetworkMemory.kindOfTransport(NetworkTransport()))
    }

    @Test
    fun currentKindChecksAllNetworksForANonVpnInternetTransportWithoutReadingAnSsid() {
        val src = source("java/com/v2ray/ang/handler/NetworkMemory.kt")
        val store = src.substringAfter("object NetworkMemoryStore")
        assertTrue(store.contains("allNetworks"), "a VPN-only active network must look through allNetworks")
        assertTrue(store.contains("NET_CAPABILITY_INTERNET"))
        assertTrue(store.contains("NET_CAPABILITY_VALIDATED"), "validated networks are preferred")
        assertTrue(store.contains("TRANSPORT_VPN"))
        assertTrue(store.contains("NetworkMemory.kindOfTransport("))
        // Still transport capabilities only: nothing here touches an SSID, BSSID or a location permission.
        assertFalse(src.contains("WifiManager"))
        assertFalse(src.contains("getBSSID"))
        assertFalse(src.contains("WifiInfo"))
        assertFalse(src.contains("accessPoint"))
        assertFalse(src.contains("ACCESS_FINE_LOCATION"))
    }

    @Test
    fun oldSingleSlotMemoriesAreSeededIntoTheHistoryOnceWithoutDuplicating() {
        val existing = listOf(historyEntry("g-new", NetworkKind.WIFI, at = 500L))
        val seeds = listOf(
            NetworkMemory.historyEntryFromMemory(
                NetworkKind.MOBILE,
                NetworkMemoryEntry("decoy222", "Decoy222 DE", "VLESS · REALITY", 100L)
            ),
            NetworkMemory.historyEntryFromMemory(
                NetworkKind.WIFI,
                NetworkMemoryEntry("g-new", "already there", "AETHER", 50L)
            ),
            NetworkMemory.historyEntryFromMemory(
                NetworkKind.OTHER,
                NetworkMemoryEntry("ether-1", "Ethernet cfg", "TROJAN", 300L)
            ),
        )
        val seeded = NetworkMemory.seedHistory(existing, seeds)
        // Newest first; the wifi seed that is already in the history is not duplicated; the mobile one is added.
        assertEquals(listOf("g-new", "ether-1", "decoy222"), seeded.map { it.guid })
        assertEquals(1, seeded.count { it.guid == "g-new" }, "the wifi seed already in the history is not duplicated")
        val decoy = seeded.first { it.guid == "decoy222" }
        assertEquals(NetworkKind.MOBILE, decoy.networkKind)
        assertEquals("VLESS", decoy.configType, "the protocol comes out of the remembered mode")
        assertEquals("Decoy222 DE", decoy.remarks)
        assertEquals(100L, decoy.timestampMs)
        // Seeding again changes nothing (idempotent), and the cap is respected.
        assertEquals(seeded, NetworkMemory.seedHistory(seeded, seeds))
        assertEquals(2, NetworkMemory.seedHistory(seeded, seeds, limit = 2).size)
        assertTrue(NetworkMemory.seedHistory(seeded, seeds, limit = 0).isEmpty())
        // A seed without a guid is ignored; the same guid on another network type is its own record.
        val blank = NetworkMemoryHistoryEntry("", "x", "VLESS", NetworkKind.MOBILE, 1L)
        assertEquals(1, NetworkMemory.seedHistory(listOf(existing.first()), listOf(blank)).size)
        val otherKind = NetworkMemoryHistoryEntry("g-new", "on mobile", "AETHER", NetworkKind.MOBILE, 900L)
        assertEquals(2, NetworkMemory.seedHistory(existing, listOf(otherKind)).size)
        assertEquals("AETHER", NetworkMemory.configTypeOfMode("AETHER"))
    }

    @Test
    fun theStoreSeedsTheHistoryOnceAndAClearedHistoryStaysEmpty() {
        val src = source("java/com/v2ray/ang/handler/NetworkMemory.kt")
        val store = src.substringAfter("object NetworkMemoryStore")
        assertTrue(store.contains("PREF_NETWORK_MEMORY_HISTORY_SEEDED"))
        assertTrue(store.contains("last(kind)?.let { NetworkMemory.historyEntryFromMemory(kind, it) }"))
        assertTrue(store.contains("NetworkMemory.seedHistory(stored, seeds)"))
        assertEquals("pref_network_memory_history_seeded", AppConfig.PREF_NETWORK_MEMORY_HISTORY_SEEDED)
        assertFalse(store.substringAfter("fun clearHistory()").substringBefore("fun hintEnabled").contains("seedHistory"))
        assertTrue(store.substringAfter("fun clearHistory()").contains("PREF_NETWORK_MEMORY_HISTORY_SEEDED"))
    }

    @Test
    fun theFilterChipsWrapInsteadOfClippingTheEthernetChip() {
        val dialog = source("java/com/v2ray/ang/ui/mobile/compose/NetworkHistoryDialog.kt")
        assertTrue(dialog.contains("FlowRow("), "the chips must wrap onto two clean lines on narrow phones")
        assertFalse(dialog.contains("horizontalScroll("), "no scrolling row that cuts the last chip at the edge")
        assertTrue(dialog.contains("HISTORY_FILTERS"))
        assertTrue(dialog.contains("NetworkKind.ETHERNET"))
    }

    // ---------- Spg17: mobile carrier name + optional Wi-Fi SSID ----------

    @Test
    fun theCarrierNameComesFromOperatorThenSimWithoutAnyPermission() {
        assertEquals("Irancell", NetworkName.carrier("Irancell", "MCI"))
        assertEquals("MCI", NetworkName.carrier("  ", "MCI"), "simOperatorName is the fallback")
        assertEquals("Rightel", NetworkName.carrier(" \"Rightel\" ", null), "quotes and spaces are cleaned")
        assertEquals("", NetworkName.carrier(null, null))
        assertEquals("", NetworkName.carrier("", "   "))
        assertEquals("", NetworkName.carrier("unknown", "unknown"), "placeholders never become a name")
        // A very long name is capped so a badge never explodes.
        assertEquals(NetworkName.MAX_CHARS, NetworkName.carrier("x".repeat(200), null).length)
        // The store reads networkOperatorName then simOperatorName, and the carrier read touches no location API.
        val store = source("java/com/v2ray/ang/handler/NetworkName.kt")
        assertTrue(store.contains("networkOperatorName"))
        assertTrue(store.contains("simOperatorName"))
        val carrierFn = store.substringAfter("fun carrierName(").substringBefore("fun wifiSsid(")
        assertFalse(carrierFn.contains("ACCESS_FINE_LOCATION"))
        assertFalse(carrierFn.contains("WifiManager"))
    }

    @Test
    fun anSsidIsStrippedUnknownIsIgnoredAndTheReadNeedsLocation() {
        assertEquals("HomeNet", NetworkName.clean("\"HomeNet\""), "Android quotes the SSID")
        assertEquals("HomeNet", NetworkName.clean("  HomeNet  "))
        assertEquals("", NetworkName.clean("<unknown ssid>"), "no permission / Location off comes back as <unknown ssid>")
        assertEquals("", NetworkName.clean("unknown"))
        assertEquals("", NetworkName.clean(null))
        assertEquals("", NetworkName.clean("\"\""))
        assertEquals("Café نعناع", NetworkName.clean("\"Café نعناع\""))
        val net = source("java/com/v2ray/ang/handler/NetworkName.kt")
        val wifiFn = net.substringAfter("fun wifiSsid(").substringBefore("fun currentName(")
        assertTrue(wifiFn.contains("canReadWifiName(context)"), "the SSID is only read when Location is permitted AND on")
        assertTrue(net.contains("ACCESS_FINE_LOCATION"))
        assertTrue(net.contains("isLocationEnabled"))
        assertTrue(net.contains("hasLocationPermission(context) && isLocationEnabled(context)"))
        // currentName: carrier for Mobile, SSID for Wi-Fi only, nothing for Ethernet/Other.
        val current = net.substringAfter("fun currentName(")
        assertTrue(current.contains("NetworkKind.MOBILE -> carrierName(context)"))
        assertTrue(current.contains("NetworkKind.WIFI -> wifiSsid(context).orEmpty()"))
        assertTrue(current.contains("else -> \"\""))
    }

    @Test
    fun aHistoryRecordWithANetworkNameRoundTripsAndLegacyRecordsStillLoad() {
        val mobile = NetworkMemoryHistoryEntry("g-mob", "Decoy222 DE", "VLESS", NetworkKind.MOBILE, 500L, "Irancell")
        val parsed = NetworkMemory.parseHistoryEntry(NetworkMemory.encodeHistoryEntry(mobile))
        assertEquals(mobile, parsed)
        assertEquals("Irancell", parsed!!.networkName)
        // A record written before Spg17 has no networkName: it still parses, with an empty name.
        val legacyRaw = """{"guid":"g-old","remarks":"Old wifi","configType":"AETHER","networkKind":"wifi","timestampMs":123}"""
        val legacy = NetworkMemory.parseHistoryEntry(legacyRaw)!!
        assertEquals("", legacy.networkName)
        assertEquals("Old wifi", legacy.remarks)
        // Blank names are omitted from the stored JSON, keeping records compact.
        val unnamed = NetworkMemoryHistoryEntry("g-w", "Wifi", "VLESS", NetworkKind.WIFI, 9L, "")
        assertFalse(NetworkMemory.encodeHistoryEntry(unnamed).contains("networkName"))
        // A whole legacy history array (no networkName anywhere) is read without loss.
        val legacyList = NetworkMemory.parseHistory("[$legacyRaw]")
        assertEquals(1, legacyList.size)
        assertEquals("g-old", legacyList.first().guid)
        assertEquals("", legacyList.first().networkName)
        // Placeholders never reach storage.
        val dirty = NetworkMemory.encodeHistoryEntry(unnamed.copy(networkName = "<unknown ssid>"))
        assertFalse(dirty.contains("networkName"))
        // The name survives the encodeHistory/parseHistory round trip.
        val withNames = listOf(mobile, unnamed.copy(networkName = "HomeNet"))
        assertEquals(withNames, NetworkMemory.parseHistory(NetworkMemory.encodeHistory(withNames)))
    }

    @Test
    fun theNetworkLabelShowsTypeAndNameAndWifiNameOnlyFillsBlankWifiRecords() {
        assertEquals("Wi-Fi · HomeNet", NetworkName.label("Wi-Fi", "HomeNet"))
        assertEquals("Mobile · Irancell", NetworkName.label("Mobile", "\"Irancell\""))
        assertEquals("Ethernet", NetworkName.label("Ethernet", ""))
        assertEquals("Other", NetworkName.label("Other", null))
        assertEquals("Wi-Fi", NetworkName.label("Wi-Fi", "<unknown ssid>"), "a placeholder never becomes a name")
        assertEquals("Wi-Fi · VeryLongNetw…", NetworkName.label("Wi-Fi", "VeryLongNetworkNameHere", maxNameChars = 13))

        val wifiBlank = NetworkMemoryHistoryEntry("g1", "A", "VLESS", NetworkKind.WIFI, 3L, "")
        val wifiNamed = NetworkMemoryHistoryEntry("g2", "B", "VLESS", NetworkKind.WIFI, 2L, "Cafe")
        val mobile = NetworkMemoryHistoryEntry("g3", "C", "AETHER", NetworkKind.MOBILE, 1L, "MCI")
        val filled = NetworkName.withWifiName(listOf(wifiBlank, wifiNamed, mobile), "\"HomeNet\"")
        assertEquals("HomeNet", filled[0].networkName, "a blank Wi-Fi record gets the revealed SSID")
        assertEquals("Cafe", filled[1].networkName, "an existing Wi-Fi name is never overwritten")
        assertEquals("MCI", filled[2].networkName, "Mobile carriers are untouched by the Wi-Fi reveal")
        assertEquals(
            listOf(wifiBlank, wifiNamed, mobile),
            NetworkName.withWifiName(listOf(wifiBlank, wifiNamed, mobile), "<unknown ssid>")
        )
        assertEquals(
            listOf(wifiBlank, wifiNamed, mobile),
            NetworkName.withWifiName(listOf(wifiBlank, wifiNamed, mobile), null)
        )
    }

    @Test
    fun theStoreRemembersTheCarrierOrSsidNameAndFillsWifiNamesOnly() {
        val src = source("java/com/v2ray/ang/handler/NetworkMemory.kt")
        val store = src.substringAfter("object NetworkMemoryStore")
        assertTrue(store.contains("networkName: String = \"\""), "remember carries the optional network name")
        assertTrue(store.contains("NetworkName.clean(networkName)"))
        assertTrue(store.contains("kind == NetworkKind.MOBILE || kind == NetworkKind.WIFI"), "only Mobile and Wi-Fi keep a name")
        assertTrue(store.contains("fun applyWifiName(ssid: String): Boolean"))
        assertTrue(store.contains("NetworkName.withWifiName(current, clean)"))
        // MainViewModel names the network on a successful connect and saves a revealed Wi-Fi name.
        val vm = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(vm.contains("NetworkNameStore.currentName(context, kind)"))
        assertTrue(vm.contains("NetworkMemoryStore.applyWifiName(ssid)"))
        assertTrue(vm.contains("MainAction.SaveWifiName"))
        // The screen only asks for Location from the optional button; nothing requests it on launch.
        val screen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        assertTrue(screen.contains("RequestPermission()"))
        assertTrue(screen.contains("Manifest.permission.ACCESS_FINE_LOCATION"))
        assertTrue(screen.contains("onRequestWifiName = onRequestWifiName"))
        assertTrue(screen.contains("NetworkNameStore.wifiSsid(context)"))
        // Manifest already declares ACCESS_FINE_LOCATION: Spg17 adds no new permission.
        val manifest = source("AndroidManifest.xml")
        assertEquals(1, Regex("android.permission.ACCESS_FINE_LOCATION").findAll(manifest).count())
    }
}
