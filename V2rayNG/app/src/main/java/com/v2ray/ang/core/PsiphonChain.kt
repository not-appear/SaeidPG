package com.v2ray.ang.core

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import java.io.BufferedReader
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * SaeidPG 2.4.9-Spg8: the general "Chain through Psiphon" option for regular Xray configs
 * (VLESS / VMess / Trojan / Shadowsocks / SOCKS / HTTP), reusing the ALREADY BUNDLED
 * `libpsiphon-tunnel-core.so` (~0 MB extra APK size).
 *
 * How it works:
 *  - the bundled stock Psiphon console client (`Psiphon-Labs/psiphon-tunnel-core`, the same static
 *    linux/arm64 binary the Aether core runs as `AETHER_PSIPHON_BIN`) is started as its own process
 *    with a standard config JSON and `-config`, `-dataRootDirectory`, `-formatNotices` and (when the
 *    user keeps the bundled list on) `-serverList <unpacked psiphon_servers.dat>`;
 *  - it opens a local SOCKS5 proxy on a loopback port;
 *  - the Xray configuration gets one extra SOCKS outbound tagged [TAG_OUTBOUND] to that port, and
 *    every proxy outbound that dials the network gets `streamSettings.sockopt.dialerProxy =
 *    "psiphon-chain"`, so the profile's connection is dialled through the Psiphon tunnel
 *    (app → Xray → Psiphon exit → profile server → internet).
 *
 * What the bundled stock library supports (verified from its Go symbols/strings):
 *  - standard ConsoleClient flags `-config`, `-dataRootDirectory`, `-serverList`, `-formatNotices`;
 *  - standard config fields: LocalSocksProxyPort, LocalHttpProxyPort, DisableLocalHTTPProxy,
 *    EgressRegion, PropagationChannelId, SponsorId, DataRootDirectory, UseIndistinguishableTLS,
 *    RemoteServerListUrl / RemoteServerListSignaturePublicKey / RemoteServerListDownloadFilename,
 *    and `LimitTunnelProtocols` (used here for the Automatic / CDN fronting only / Direct only modes);
 *  - its own upstream transport catalogue (FRONTED-MEEK(-HTTP)-OSSH, UNFRONTED-MEEK(-HTTP)-OSSH,
 *    DIRECT, SSH/OSSH, QUIC, CONJURE …).
 *
 * What it does NOT have (unlike ShirOKhorshid's patched fork):
 *  - no custom "parallel dial" scheduler / parallel CDN edge scan flag;
 *  - no user-facing custom CDN Edge IP / SNI override flag in the console client (the stock config
 *    has legacy MeekFronting* fields, but modern provider specs come from the broker; this app does
 *    NOT expose fake switches for settings the bundled core cannot honour);
 *  - no fork-specific tuning knobs. No such switches are shown in the UI.
 */
object PsiphonChain {

    /** The Xray outbound tag of the bundled Psiphon SOCKS listener. */
    const val TAG_OUTBOUND = "psiphon-chain"

    /** Config types the chain applies to cleanly (same eligible Xray outbound types as the CF preset). */
    val ELIGIBLE_TYPES: Set<com.v2ray.ang.enums.EConfigType> = CloudflareDialModePreset.ELIGIBLE_TYPES

    /** Transport modes of the Psiphon client (the same three words as the Aether Psiphon mode). */
    const val MODE_AUTO = "auto"
    const val MODE_CDN = "cdn"
    const val MODE_DIRECT = "direct"

    /**
     * The stock Psiphon protocol names (protocol.TunnelProtocol constants) used by the mode filters.
     *
     * SaeidPG 2.4.9-Spg9: checked against the bundled `libpsiphon-tunnel-core.so` (stock
     * Psiphon-Labs/psiphon-tunnel-core v0.0.0-20260828000332) and its protocol.TunnelProtocol
     * constants. The old list had `UNFRONTED-MEEK-HTTP-OSSH` and `DIRECT`, names the stock client
     * does not know (the real unfronted HTTP name is `UNFRONTED-MEEK-HTTPS-OSSH`), which made
     * `LimitTunnelProtocols.Validate()` reject the Direct-only config at init. The CDN list now
     * carries the real CDN-fronted protocols the bundled binary supports (the same set Aether's
     * Psiphon mode uses); QUIC fronting stays out because the default-disabled stock protocols
     * (`DefaultDisabledTunnelProtocols`) cannot be selected by a client.
     */
    val CDN_FRONTING_PROTOCOLS: List<String> = listOf(
        "FRONTED-MEEK-CDN-OSSH",
        "FRONTED-MEEK-CDN-HTTP-OSSH",
        "FRONTED-MEEK-OSSH",
        "FRONTED-MEEK-HTTP-OSSH",
    )
    val DIRECT_ONLY_PROTOCOLS: List<String> = listOf(
        "SSH",
        "OSSH",
        "TLS-OSSH",
        "UNFRONTED-MEEK-OSSH",
        "UNFRONTED-MEEK-HTTPS-OSSH",
        "UNFRONTED-MEEK-SESSION-TICKET-OSSH",
        "SHADOWSOCKS-OSSH",
    )

    /** Modes the picker may offer (only these three are real). */
    val MODES: List<String> = listOf(MODE_AUTO, MODE_CDN, MODE_DIRECT)

    fun normalizedMode(mode: String?): String = when (mode?.trim()?.lowercase(Locale.ROOT)) {
        MODE_CDN -> MODE_CDN
        MODE_DIRECT -> MODE_DIRECT
        else -> MODE_AUTO
    }

    fun modeLabel(mode: String?): String = when (normalizedMode(mode)) {
        MODE_CDN -> "CDN fronting only"
        MODE_DIRECT -> "Direct only"
        else -> "Automatic"
    }

    /**
     * SaeidPG 2.4.9-Spg9: [label] with the upper-case two-letter exit country in parentheses when
     * [region] names one, e.g. `PSIPHON (DE)`; a blank region (Any country) keeps just the label,
     * never `()`.
     */
    fun withRegionLabel(label: String, region: String?): String {
        val code = normalizeRegion(region) ?: return label
        return "$label ($code)"
    }

    /** A two-letter ISO-3166 exit country code (upper-case), or null for "Any country" (blank). */
    fun normalizeRegion(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.length != 2 || !text.all { it in 'a'..'z' || it in 'A'..'Z' }) return null
        return text.uppercase(Locale.ROOT)
    }

    fun isValidRegion(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        return text.isEmpty() || normalizeRegion(text) != null
    }

    /** Whether this profile takes the chain and has it switched on. */
    fun isActive(profile: ProfileItem): Boolean =
        profile.psiphonChainEnabled == true && profile.configType in ELIGIBLE_TYPES

    /**
     * The tunnel-protocol filter for [mode]: null for Automatic (no `LimitTunnelProtocols`, Psiphon
     * chooses its best), the stock FRONTED-MEEK fronting protocols for CDN fronting only, and the
     * unfronted/direct protocols for Direct only.
     */
    fun protocolLimits(mode: String?): List<String>? = when (normalizedMode(mode)) {
        MODE_CDN -> CDN_FRONTING_PROTOCOLS
        MODE_DIRECT -> DIRECT_ONLY_PROTOCOLS
        else -> null
    }

    /**
     * The standard Psiphon ConsoleClient config JSON for a local SOCKS listener on [socksPort] with its
     * datastore in [dataRoot]. Only documented stock fields are written; unknown/extra knobs are absent.
     */
    fun buildConfigJson(
        socksPort: Int,
        dataRoot: String,
        mode: String?,
        region: String?,
        serverListSignatureKey: String,
    ): String {
        val obj = JsonObject()
        obj.addProperty("LocalSocksProxyPort", socksPort)
        obj.addProperty("LocalHttpProxyPort", 0)
        obj.addProperty("DisableLocalHTTPProxy", true)
        obj.addProperty("DisableLocalSocksProxy", false)
        obj.addProperty("DataRootDirectory", dataRoot)
        obj.addProperty("EgressRegion", normalizeRegion(region).orEmpty())
        // Public placeholder sponsor/propagation values used by open-source ConsoleClient builds; the
        // signed server list and the Psiphon broker supply the real server information. ClientPlatform
        // and ClientVersion are the values Aether's bundled Psiphon mode sends; the inproxy
        // probabilities stay at 0 so a chained client only opens ordinary tunnels.
        obj.addProperty("PropagationChannelId", "FFFFFFFFFFFFFFFF")
        obj.addProperty("SponsorId", "FFFFFFFFFFFFFFFF")
        obj.addProperty("ClientPlatform", "Android")
        obj.addProperty("ClientVersion", "1")
        obj.addProperty("UseIndistinguishableTLS", true)
        // The legacy field is still accepted by the bundled stock client (config.Commit promotes it
        // through promoteLegacyTransferURL, whose symbol the binary carries). The double slash is the
        // canonical Psiphon server-list URL (its S3 key starts with '/').
        obj.addProperty("RemoteServerListUrl", "https://s3.amazonaws.com//psiphon/web/mjr4-p23r-puwl/server_list_compressed")
        obj.addProperty("RemoteServerListSignaturePublicKey", serverListSignatureKey)
        obj.addProperty("RemoteServerListDownloadFilename", "remote_server_list")
        obj.addProperty("InproxyTunnelProtocolPreferProbability", 0)
        obj.addProperty("InproxyTunnelProtocolSelectionProbability", 0)
        protocolLimits(mode)?.let { limits ->
            val array = JsonArray()
            limits.forEach { array.add(it) }
            obj.add("LimitTunnelProtocols", array)
            // As in Aether's CDN/Direct Psiphon shapes: tactics must not widen a deliberate protocol filter.
            obj.addProperty("DisableTactics", true)
        }
        return obj.toString()
    }

    /**
     * Adds the Psiphon SOCKS outbound to [v2rayConfig] (Xray 26.12 flat outbound settings: address +
     * port directly in settings) and chains proxy outbounds through it via
     * `streamSettings.sockopt.dialerProxy`. Outbounds that already dial through another outbound
     * (e.g. the last hop of a proxy chain) are chained; direct/blocked/dns/loopback and the
     * built-in freedom outbounds are left untouched. Returns true when at least one outbound was chained.
     */
    fun applyToConfig(v2rayConfig: V2rayConfig, socksPort: Int): Boolean {
        if (socksPort <= 0) return false
        if (v2rayConfig.outbounds.any { it.tag == TAG_OUTBOUND }) return false
        var chained = 0
        for (outbound in v2rayConfig.outbounds) {
            if (outbound.tag == TAG_OUTBOUND) continue
            if (outbound.tag in setOf(AppConfig.TAG_DIRECT, AppConfig.TAG_BLOCKED, "dns-out", "block")) continue
            val protocol = outbound.protocol.lowercase(Locale.ROOT)
            if (protocol !in PROXY_PROTOCOLS) continue
            val existingDialer = outbound.streamSettings?.sockopt?.dialerProxy
            if (!existingDialer.isNullOrEmpty()) continue
            // Keep a streamSettings-less outbound (WireGuard) that way: its sockopt carries only
            // dialerProxy, no default "tcp" network that Xray would not expect on it.
            val stream = outbound.streamSettings ?: V2rayConfig.OutboundBean.StreamSettingsBean(network = null).also {
                outbound.streamSettings = it
            }
            val sockopt = stream.sockopt ?: V2rayConfig.OutboundBean.StreamSettingsBean.SockoptBean().also {
                stream.sockopt = it
            }
            sockopt.dialerProxy = TAG_OUTBOUND
            chained++
        }
        if (chained == 0) return false
        // SaeidPG 2.4.9-Spg9 ROOT-CAUSE FIX: Xray-core v26.12.x removed the nested SOCKS outbound
        // form. `settings.servers` fails config load with `The feature SOCKS outbound
        // "settings.servers" has been removed and migrated to flat "settings" ("address", "port"
        // ... directly in "settings")`, which aborted every start with Chain through Psiphon on. The
        // stock socks outbound now uses the flat schema Xray 26.12 validates (Configuration OK):
        // `"settings": {"address": "127.0.0.1", "port": <socksPort>}`.
        val socksSettings = V2rayConfig.OutboundBean.OutSettingsBean(
            address = AppConfig.LOOPBACK,
            port = socksPort,
        )
        v2rayConfig.outbounds.add(
            V2rayConfig.OutboundBean(
                tag = TAG_OUTBOUND,
                protocol = "socks",
                settings = socksSettings,
            )
        )
        return true
    }

    /** Xray outbound protocols whose network connection can be dialled through the Psiphon SOCKS outbound. */
    val PROXY_PROTOCOLS: Set<String> = setOf(
        "vless", "vmess", "trojan", "shadowsocks", "socks", "http", "wireguard",
        "hysteria", "hysteria2", "masquerade",
    )
}

/**
 * SaeidPG 2.4.9-Spg8: process manager of the bundled stock `libpsiphon-tunnel-core.so` for the
 * general "Chain through Psiphon" option. One client runs per active config; changing mode/region
 * restarts it. Data lives under `filesDir/psiphon-chain` (separate from Aether's Psiphon datastore).
 */
object PsiphonChainManager {

    const val BINARY_NAME = "libpsiphon-tunnel-core.so"
    private const val STATE_DIR = "psiphon-chain"
    private const val WORK_DIR = "psiphon-chain/work"

    /** How long a fresh client gets to reject its config (bad flags/keys) before Xray is handed its port. */
    private const val EARLY_EXIT_WAIT_MS = 250L

    private val lock = Any()
    private var process: Process? = null
    private var runningKey: String? = null
    private var runningPort: Int = 0

    @Volatile
    var ready: Boolean = false
        private set

    @Volatile
    var lastNotice: String? = null
        private set

    private fun binary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)

    fun isSupported(context: Context): Boolean = runCatching { binary(context).canExecute() }.getOrDefault(false)

    fun settingsKey(profile: ProfileItem): String = listOf(
        PsiphonChain.normalizedMode(profile.psiphonChainMode),
        PsiphonChain.normalizeRegion(profile.psiphonChainRegion).orEmpty(),
        (profile.psiphonChainBundledList != false).toString(),
    ).joinToString("|")

    /**
     * Starts (or reuses) the bundled Psiphon client for [profile] and returns its local SOCKS port.
     * Throws when the client is missing or cannot be started; the caller turns that into a start failure.
     */
    fun ensureRunning(context: Context, profile: ProfileItem): Int = synchronized(lock) {
        val key = settingsKey(profile)
        val current = process
        if (current != null && current.isAlive && runningKey == key && runningPort > 0) return runningPort
        stopLocked()
        val bin = binary(context)
        if (!bin.canExecute()) error("Psiphon client is not bundled in this build")
        val stateDir = File(context.filesDir, STATE_DIR).apply { mkdirs() }
        val dataDir = File(stateDir, "data").apply { mkdirs() }
        val workDir = File(context.filesDir, WORK_DIR).apply { mkdirs() }
        val port = Utils.findRandomFreePort()
        val configJson = PsiphonChain.buildConfigJson(
            socksPort = port,
            dataRoot = dataDir.absolutePath,
            mode = profile.psiphonChainMode,
            region = profile.psiphonChainRegion,
            serverListSignatureKey = PsiphonServerList.SIGNING_KEY,
        )
        val configFile = File(stateDir, "config.json")
        configFile.writeText(configJson)
        val command = mutableListOf(
            bin.absolutePath,
            "-config", configFile.absolutePath,
            "-dataRootDirectory", dataDir.absolutePath,
            "-formatNotices",
        )
        if (profile.psiphonChainBundledList != false) {
            val entries = PsiphonServerList.entriesFile(
                File(Utils.userAssetPath(context)),
                File(context.filesDir, STATE_DIR),
            ) { problem ->
                LogUtil.w(AppConfig.TAG, "PsiphonChain: psiphon_servers.dat is not usable: ${problem.message}")
            }
            if (entries != null) {
                command += listOf("-serverList", entries.absolutePath)
            }
        }
        ready = false
        lastNotice = null
        val started = try {
            ProcessBuilder(command)
                .directory(workDir)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            stopLocked()
            throw IllegalStateException("Psiphon client could not be started: ${e.message ?: e.javaClass.simpleName}", e)
        }
        process = started
        runningKey = key
        runningPort = port
        startNoticeReader(started)
        // A config the client refuses makes it exit during init (e.g. an unknown LimitTunnelProtocols
        // name or a missing DataRootDirectory). Report that exit and the last notice instead of handing
        // Xray a port nobody listens on; the process is gone by then but the state must be cleared too.
        val exitedEarly = try {
            started.waitFor(EARLY_EXIT_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (exitedEarly) {
            val detail = lastNotice?.takeIf { it.isNotBlank() } ?: "Psiphon client exited right after start"
            stopLocked()
            throw IllegalStateException(detail)
        }
        LogUtil.i(AppConfig.TAG, "PsiphonChain: started Psiphon client on 127.0.0.1:$port (${command.drop(1).joinToString(" ")})")
        return port
    }

    private fun startNoticeReader(started: Process) {
        Thread {
            try {
                BufferedReader(started.inputStream.reader()).useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trim()
                        if (line.isNotEmpty()) {
                            lastNotice = line
                            LogUtil.i(AppConfig.TAG, "PsiphonChain: $line")
                            // `-formatNotices` lines carry the notice type and its JSON data, so the
                            // AvailableEgressRegions report enriches the region picker like Aether's.
                            PsiphonServerList.regionsOfNotice(line)?.let(PsiphonServerList::remember)
                            val lower = line.lowercase(Locale.ROOT)
                            if ("tunnel established" in lower || "connected to" in lower || "tunnel connection" in lower ||
                                "tunnelconnected" in lower || "connectedserver" in lower
                            ) {
                                ready = true
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream closed when the process stops.
            }
        }.apply { isDaemon = true; name = "psiphon-chain-notices"; start() }
    }

    fun currentPort(): Int = synchronized(lock) { runningPort }

    /**
     * The exit countries the bundled server list offers, plus those Psiphon reported at runtime and
     * the fallback list when no list could be read; the same source the Aether Psiphon picker uses.
     */
    fun availableRegions(context: Context): List<String> {
        val entries = runCatching {
            PsiphonServerList.entriesFile(
                File(Utils.userAssetPath(context)),
                File(context.filesDir, STATE_DIR),
            ) { problem ->
                LogUtil.w(AppConfig.TAG, "PsiphonChain: psiphon_servers.dat is not usable: ${problem.message}")
            }
        }.getOrNull()
        val listed = entries?.let { file ->
            runCatching { PsiphonServerList.regions(file.readText()) }.getOrDefault(emptySet())
        }.orEmpty()
        return PsiphonRegions.codes(listed = listed, remembered = PsiphonServerList.remembered())
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun stopLocked() {
        val running = process
        process = null
        runningKey = null
        runningPort = 0
        ready = false
        lastNotice = null
        if (running != null) {
            try {
                running.destroy()
                // Reap the child so no zombie stays behind; escalate when it ignores the signal.
                if (!running.waitFor(500, TimeUnit.MILLISECONDS)) {
                    running.destroyForcibly()
                    running.waitFor(500, TimeUnit.MILLISECONDS)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                runCatching { running.destroyForcibly() }
            } catch (_: Exception) {
                runCatching { running.destroyForcibly() }
            }
        }
    }

    /** Forgets what Psiphon learned: stops the client and deletes its datastore. */
    fun clearData(context: Context): Boolean = synchronized(lock) {
        stopLocked()
        val dir = File(context.filesDir, STATE_DIR)
        val deleted = runCatching { if (dir.exists()) dir.deleteRecursively() else true }.getOrDefault(false)
        LogUtil.i(AppConfig.TAG, "PsiphonChain: data cleared=$deleted")
        deleted
    }
}
