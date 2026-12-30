package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.google.gson.JsonParser
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Unit tests for the SaeidP (Windows) backup import: zip layout, schema mapping, scopes and Merge/Replace. */
class SaeidPBackupImportTest {

    @TempDir
    lateinit var tempDir: Path

    // ---------------------------------------------------------------- fixtures

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = File(tempDir.toFile(), "backup_${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun subRow(
        id: String,
        remarks: String,
        url: String,
        enabled: Boolean = true,
        userAgent: String? = null,
        filter: String? = null,
        requestHeaders: String? = null,
        overrideAddress: String? = null,
        overridePort: Int? = null,
        interval: Int? = null,
        updateTime: Long? = null,
        categoryId: String? = null,
        cfEnabled: Boolean = false,
        cfMode: String? = null,
        cfIpv6: String? = null,
        cfIpv4: String? = null,
        cfDomain: String? = null,
        sort: Int = 0,
        subItemType: Int = 2,
        prev: String? = null,
        next: String? = null,
    ) = SaeidPRow(
        mapOf(
            "Id" to id, "Remarks" to remarks, "Url" to url, "Enabled" to enabled,
            "UserAgent" to userAgent, "Filter" to filter, "RequestHeaders" to requestHeaders,
            "OverrideAddress" to overrideAddress, "OverridePort" to overridePort,
            "AutoUpdateInterval" to interval, "UpdateTime" to updateTime,
            "CategoryId" to categoryId, "CfDialModeEnabled" to cfEnabled, "CfDialModeMode" to cfMode,
            "CfDialModeIpv6" to cfIpv6, "CfDialModeIpv4" to cfIpv4, "CfDialModeDomain" to cfDomain,
            "Sort" to sort, "SubItemType" to subItemType, "PrevProfile" to prev, "NextProfile" to next,
        ).filterValues { it != null }
    )

    private fun profileRow(
        type: Int,
        subId: String = "",
        indexId: String = "idx-${System.nanoTime()}",
        remarks: String = "p",
        address: String? = "example.com",
        port: Int? = 443,
        password: String? = null,
        username: String? = null,
        extra: Map<String, Any?> = emptyMap(),
    ): SaeidPRow {
        val map = LinkedHashMap<String, Any?>()
        map["IndexId"] = indexId
        map["ConfigType"] = type
        map["Subid"] = subId
        map["Remarks"] = remarks
        map["Address"] = address
        map["Port"] = port
        map["Password"] = password
        map["Username"] = username
        map.putAll(extra)
        return SaeidPRow(map)
    }

    private class FakeSource(
        private val tables: Map<String, List<SaeidPRow>>,
        private val configJson: String? = null,
        private val files: Map<String, ByteArray> = emptyMap(),
    ) : SaeidPBackupSource {
        override fun rows(table: String): List<SaeidPRow> = tables[table].orEmpty()
        override fun configJson(): String? = configJson
        override fun file(relativePath: String): ByteArray? =
            files[relativePath] ?: files.entries.firstOrNull { it.key.equals(relativePath, true) }?.value

        override fun filesIn(folder: String): List<String> = files.keys.filter { path ->
            val normalized = folder.trim('/')
            path.startsWith("$normalized/") && !path.removePrefix("$normalized/").contains('/')
        }
    }

    private class FakeStore : SaeidPImportStore {
        val subs = LinkedHashMap<String, SubscriptionItem>()
        val profiles = LinkedHashMap<String, ProfileItem>()
        val raws = HashMap<String, String>()
        val direct = mutableListOf<String>()
        var directEnabled = true
        var rules = mutableListOf<RulesetItem>()
        var iranMode = "own"
        val keyFiles = LinkedHashMap<String, ByteArray>()
        var backupResult: String? = "cache/backup/safety.zip"
        val events = mutableListOf<String>()
        private var seq = 0
        private fun next(prefix: String) = "$prefix-${++seq}"

        override fun listSubscriptions(): List<StoredSubscription> =
            subs.map { StoredSubscription(it.key, it.value) }

        override fun saveSubscription(guid: String?, item: SubscriptionItem, category: String?): String? {
            val key = guid ?: next("sub")
            events += "sub:$key"
            subs[key] = if (!category.isNullOrBlank()) item.copy(category = category) else item
            return key
        }

        override fun listProfiles(subId: String): List<StoredProfile> =
            profiles.filterValues { it.subscriptionId == subId }
                .map { StoredProfile(it.key, it.value, raws[it.key]) }

        override fun saveProfile(guid: String?, profile: ProfileItem, rawConfig: String?): String? {
            val key = guid ?: next("p")
            events += "profile:$key"
            profiles[key] = profile
            if (rawConfig != null) raws[key] = rawConfig
            return key
        }

        override fun deleteProfile(guid: String): Boolean {
            events += "delete:$guid"
            raws.remove(guid)
            return profiles.remove(guid) != null
        }

        override fun directExceptionEntries(): List<String> = direct.toList()
        override fun directExceptionsEnabled(): Boolean = directEnabled
        override fun saveDirectExceptions(entries: List<String>, enabled: Boolean) {
            events += "direct"
            direct.clear()
            direct.addAll(entries)
            directEnabled = enabled
        }

        override fun storedRoutingRulesets(): List<RulesetItem> = rules.toList()
        override fun saveRoutingRulesets(rules: List<RulesetItem>) {
            events += "rules"
            this.rules = rules.toMutableList()
        }

        override fun iranPresetMode(): String = iranMode
        override fun saveIranPresetMode(mode: String) {
            events += "iran"
            iranMode = mode
        }

        override fun aetherKeyFilesPresent(): Set<String> = keyFiles.keys.toSet()
        override fun writeAetherKeyFile(name: String, bytes: ByteArray): Boolean {
            events += "key:$name"
            keyFiles[name] = bytes
            return true
        }

        override fun createSafetyBackup(): String? {
            events += "backup"
            return backupResult
        }
    }

    private val customJson =
        """{"remarks":"raw","outbounds":[{"protocol":"vless","settings":{"address":"198.51.100.7","port":8443}}]}"""

    /** Custom configs are stored pretty-printed; compare the JSON trees. */
    private fun assertSameJson(expected: String, actual: String?) {
        assertNotNull(actual)
        assertEquals(JsonParser.parseString(expected), JsonParser.parseString(actual))
    }

    private fun sampleData(): SaeidPBackupData {
        val tables = mapOf(
            "SubCategoryItem" to listOf(SaeidPRow(mapOf("Id" to "cat-1", "Name" to "Work", "Sort" to 1))),
            "SubItem" to listOf(
                subRow(
                    "sub-a", "A", "https://a.example/sub", userAgent = "UA-A", filter = "HK",
                    interval = 60, updateTime = 1_700_000_000L, categoryId = "cat-1", sort = 1
                ),
                subRow("sub-b", "B", "https://b.example/sub", enabled = false, interval = 0, sort = 2),
                subRow("sub-g", "My Group", "", subItemType = 1, sort = 3),
            ),
            "ProfileItem" to listOf(
                profileRow(
                    5, "sub-a", indexId = "a1", remarks = "vless-a1", address = "a1.example.com", port = 443,
                    password = "uuid-a1",
                    extra = mapOf(
                        "Network" to "raw", "StreamSecurity" to "reality", "Sni" to "www.google.com",
                        "Fingerprint" to "chrome", "PublicKey" to "pub-a1", "ShortId" to "sid-a1", "SpiderX" to "/spx",
                        "Alpn" to "h2,http/1.1", "CipherSuites" to "TLS_AES_128_GCM_SHA256",
                        "CurvePreferences" to "X25519", "EnableSessionResumption" to true,
                        "AllowInsecure" to "false", "DialMode" to "Decoy222.auto.chatgpt.com",
                        "TcpUserTimeout" to 30000, "TargetStrategy" to "ForceIPv4v6", "Finalmask" to """{"tcp":[]}""",
                        "ProtoExtra" to """{"Flow":"xtls-rprx-vision","VlessEncryption":"none"}""",
                        "TransportExtra" to """{"RawHeaderType":"none","Host":"cdn.example.com","Path":"/ws"}""",
                        "MuxExtra" to """{"Xray":{"Enabled":true,"MaxInnerConns":8,"XudpMaxInnerConns":16,"XudpProxyUDP443":"allow","MaxReuseTimes":3,"XudpMaxReuseTimes":4}}""",
                        "CfDialModeEnabled" to true, "CfDialModeMode" to "IPV4_DECOY",
                        "CfDialModeIpv4" to "188.114.99.0", "CfDialModeDomain" to "chatgpt.com",
                        "CfDialModeSource" to "PROFILE", "CfDialModeHasOriginal" to true,
                        "CfDialModeOrigAddress" to "orig.example.com", "CfDialModeOrigDialMode" to "orig-dm",
                        "CfDialModeOrigFinalmask" to "", "CfDialModeOrigEchConfigList" to null,
                        "CfDialModeOrigFingerprint" to "chrome",
                    )
                ),
                profileRow(
                    1, "sub-a", indexId = "a2", remarks = "vmess-a2", address = "a2.example.com", port = 8443,
                    password = "11111111-1111-1111-1111-111111111111",
                    extra = mapOf(
                        "Network" to "ws", "StreamSecurity" to "tls", "Sni" to "a2.example.com",
                        "ProtoExtra" to """{"VmessSecurity":"aes-128-gcm"}""",
                        "TransportExtra" to """{"Host":"a2.example.com","Path":"/vm"}""",
                    )
                ),
                profileRow(
                    8, "sub-a", indexId = "a-skip", remarks = "tuic-a", address = "t.example.com", port = 443,
                    password = "pw"
                ),
                profileRow(
                    5, "sub-a", indexId = "a-bad", remarks = "no-password", address = "bad.example.com", port = 443
                ),
                profileRow(
                    7, "sub-b", indexId = "b1", remarks = "hy2-b1", address = "b1.example.com", port = 443,
                    password = "hy2pw",
                    extra = mapOf(
                        "Network" to "hysteria", "StreamSecurity" to "tls", "Sni" to "b1.example.com",
                        "Alpn" to "h3", "AllowInsecure" to "true", "CertSha" to "certsha-b1",
                        "ProtoExtra" to """{"SalamanderPass":"salam","GeckoMinPacketSize":"512","GeckoMaxPacketSize":"1200","Ports":"20000-30000","HopInterval":"30","UpMbps":50,"DownMbps":100}"""
                    )
                ),
                profileRow(
                    9, "sub-b", indexId = "b2", remarks = "wg-b2", address = "b2.example.com", port = 2408,
                    password = "wg-private",
                    extra = mapOf(
                        "ProtoExtra" to """{"WgPublicKey":"wg-public","WgPresharedKey":"wg-psk","WgInterfaceAddress":"172.16.0.2/32","WgReserved":"1,2,3","WgMtu":1380,"WgDns":"1.1.1.1"}""",
                        "Network" to "raw"
                    )
                ),
                profileRow(
                    3, "sub-b", indexId = "b3", remarks = "ss-b3", address = "b3.example.com", port = 8388,
                    password = "ss-pw",
                    extra = mapOf("ProtoExtra" to """{"SsMethod":"aes-256-gcm"}""", "Network" to "raw")
                ),
                profileRow(
                    4, "sub-b", indexId = "b4", remarks = "socks-b4", address = "b4.example.com", port = 1080,
                    username = "su", password = "sp"
                ),
                profileRow(
                    10, "sub-b", indexId = "b5", remarks = "http-b5", address = "b5.example.com", port = 8080,
                    username = "hu", password = "hp"
                ),
                profileRow(
                    6, "sub-b", indexId = "b6", remarks = "trojan-b6", address = "b6.example.com", port = 443,
                    password = "tj-pw", extra = mapOf("Network" to "raw", "StreamSecurity" to "tls", "Sni" to "b6.example.com")
                ),
                profileRow(
                    2, "sub-g", indexId = "g1", remarks = "custom-g1", address = "custom/abc.json", port = 0,
                    password = null, extra = mapOf("CoreType" to 2)
                ),
                profileRow(
                    500, "sub-g", indexId = "g2", remarks = "Aether-g2", address = "162.159.192.1", port = 2408,
                    password = null,
                    extra = mapOf(
                        "ProtoExtra" to """{"AetherProtocol":"masque","AetherTransport":"h3","AetherScanMode":"balanced","AetherEch":true,"AetherDns":"1.1.1.1","AetherExitLoc":"DE","AetherPsiphon":"chain","AetherPsiphonMode":"auto","AetherPsiphonRegion":"us","AetherTorBridges":"own","AetherTorBridgeLines":"obfs4 line","AetherHandshakeVia":"de"}""",
                        "TransportExtra" to """{"Host":"h"}""",
                    )
                ),
                profileRow(
                    14, "sub-g", indexId = "g3", remarks = "masque-g3", address = "m.example.com", port = 443,
                    password = "warp-private",
                    extra = mapOf(
                        "Alpn" to "h3", "Sni" to "m.example.com",
                        "ProtoExtra" to """{"MasquePath":"/mp","MasqueHeaders":"X-Test: yes\nAuthorization: Bearer t","WarpPublicKey":"warp-pub","WarpAddress":"172.16.0.2/32,2606:4700::2/128"}""",
                    )
                ),
                profileRow(
                    12, "sub-a", indexId = "a-naive", remarks = "naive-a", address = "n.example.com", port = 443
                ),
                profileRow(
                    8, "sub-a", indexId = "a-naive2", remarks = "tuic-a2", address = "n2.example.com", port = 443
                ),
                profileRow(
                    5, "ghost-sub", indexId = "u1", remarks = "ungrouped-u1", address = "u1.example.com", port = 443,
                    password = "uuid-u1", extra = mapOf("Network" to "raw")
                ),
                profileRow(
                    2, "sub-g", indexId = "g-bad", remarks = "custom-missing", address = "missing.json", port = 0,
                    extra = mapOf("CoreType" to 2)
                ),
                profileRow(
                    2, "sub-g", indexId = "g-mihomo", remarks = "custom-mihomo", address = "custom/abc.json", port = 0,
                    extra = mapOf("CoreType" to 13)
                ),
            ),
            "RoutingItem" to listOf(
                SaeidPRow(
                    mapOf(
                        "Id" to "r-other", "Remarks" to "Whitelist", "IsActive" to false, "Enabled" to true,
                        "Sort" to 1, "RuleSet" to """[{"outboundTag":"direct","domain":["geosite:cn"]}]""",
                        "FinalOutboundTag" to "proxy"
                    )
                ),
                SaeidPRow(
                    mapOf(
                        "Id" to "r-iran", "Remarks" to SaeidPBackupParser.IRAN_PRESET_ROUTING_REMARKS,
                        "IsActive" to true, "Enabled" to true, "Sort" to 2,
                        "RuleSet" to """
                            [
                              {"outboundtag":"block","port":"443","network":"udp","enabled":true,"remarks":"udp443"},
                              {"outboundTag":"direct","protocol":["bittorrent"],"enabled":true,"remarks":"torrent"},
                              {"outboundTag":"direct","domain":["domain:ir","geosite:category-ir"],"enabled":true,"remarks":"Iran domains"},
                              {"outboundTag":"direct","ip":["geoip:ir"],"enabled":true,"remarks":"Iran IP"},
                              {"outboundTag":"proxy","port":"0-65535","enabled":true,"remarks":"Proxy rest"},
                              {"outboundTag":"dns-out","domain":["geosite:private"],"ruleType":2,"enabled":true}
                            ]
                        """.trimIndent(),
                        "FinalOutboundTag" to "proxy"
                    )
                ),
            ),
        )
        val config = """
            {
              "SmartItem": { "Enabled": false, "IranPresetEnabled": true },
              "DirectExceptionsItem": { "Enabled": true, "Entries": ["example.com", "geoip:ir", "bad..host"] }
            }
        """.trimIndent()
        val files = mapOf(
            "custom/abc.json" to customJson.toByteArray(),
            "aether/aether.toml" to "wg-key".toByteArray(),
            "aether/aether-masque.toml" to "m-key".toByteArray(),
            "aether/psiphon-servers.txt" to "ignored".toByteArray(),
        )
        return SaeidPBackupParser.parse(FakeSource(tables, config, files))
    }

    // ---------------------------------------------------------------- ZIP layout

    @Test
    fun standardZipLayoutIsDetected() {
        val result = SaeidPBackupLayout.inspect(
            listOf(
                "guiConfigs/guiNDB.db", "guiConfigs/guiNConfig.json",
                "guiConfigs/aether/aether.toml", "guiConfigs/custom/abc.json"
            )
        )
        assertTrue(result is SaeidPBackupLayout.Inspection.Valid)
        result as SaeidPBackupLayout.Inspection.Valid
        assertEquals("guiConfigs/", result.prefix)
        assertEquals(
            listOf("guiNDB.db", "guiNConfig.json", "aether/aether.toml", "custom/abc.json"),
            result.files
        )
    }

    @Test
    fun wrappedZipLayoutIsDetected() {
        val result = SaeidPBackupLayout.inspect(
            listOf(
                "SaeidP_Backup_2026-12-30/guiConfigs/guiNDB.db",
                "SaeidP_Backup_2026-12-30/guiConfigs/guiNConfig.json",
                "SaeidP_Backup_2026-12-30/guiConfigs/aether/aether-masque.toml",
                "__MACOSX/SaeidP_Backup_2026-12-30/guiConfigs/._guiNDB.db"
            )
        )
        assertTrue(result is SaeidPBackupLayout.Inspection.Valid)
        result as SaeidPBackupLayout.Inspection.Valid
        assertEquals("SaeidP_Backup_2026-12-30/guiConfigs/", result.prefix)
        assertEquals(
            listOf("guiNDB.db", "guiNConfig.json", "aether/aether-masque.toml"),
            result.files
        )
    }

    @Test
    fun aZipWithoutTheDatabaseIsNotASaeidPBackup() {
        assertEquals(
            SaeidPBackupLayout.Inspection.MissingDatabase,
            SaeidPBackupLayout.inspect(listOf("guiConfigs/guiNConfig.json", "guiConfigs/aether/aether.toml"))
        )
        assertEquals(SaeidPBackupLayout.Inspection.MissingDatabase, SaeidPBackupLayout.inspect(emptyList()))
    }

    @Test
    fun pathTraversalAndUnsafeEntryNamesAreRejected() {
        val unsafe = listOf(
            "guiConfigs/../evil.txt",
            "../evil.txt",
            "/etc/passwd",
            "guiConfigs\\..\\evil.txt",
            "C:\\evil.txt",
            "guiConfigs/a\u0000b.json",
            "./guiConfigs/guiNDB.db",
        )
        for (entry in unsafe) {
            val result = SaeidPBackupLayout.inspect(listOf("guiConfigs/guiNDB.db", entry))
            assertTrue(result is SaeidPBackupLayout.Inspection.UnsafeEntry, entry)
            assertEquals(entry, (result as SaeidPBackupLayout.Inspection.UnsafeEntry).entry)
        }
    }

    @Test
    fun duplicateDestinationsAreRejected() {
        val result = SaeidPBackupLayout.inspect(
            listOf("guiConfigs/guiNDB.db", "guiConfigs/custom/a.json", "guiConfigs\\custom\\A.json")
        )
        assertTrue(result is SaeidPBackupLayout.Inspection.UnsafeEntry)
    }

    @Test
    fun zipBackupReadsFilesAndRejectsUnsafeArchives() {
        val good = zip(
            "guiConfigs/guiNDB.db" to "db-bytes",
            "guiConfigs/guiNConfig.json" to "{}",
            "guiConfigs/aether/aether.toml" to "wg-key",
            "guiConfigs/aether/other.txt" to "x",
        )
        SaeidPZipBackup(good).use { archive ->
            assertEquals("db-bytes", String(archive.read("guiNDB.db")!!))
            assertEquals("{}", String(archive.read("guinconfig.json")!!))
            assertEquals(
                listOf("aether/aether.toml", "aether/other.txt"),
                archive.filesIn("aether")
            )
            assertNull(archive.read("missing.json"))
            assertNull(archive.read("guiNDB.db", maxBytes = 2))
        }

        val traversal = zip(
            "guiConfigs/guiNDB.db" to "db",
            "guiConfigs/../evil.txt" to "bad",
        )
        val error = assertThrows(SaeidPImportException::class.java) { SaeidPZipBackup(traversal).use { } }
        assertEquals(SaeidPImportError.UNSAFE_ENTRY, error.error)

        val notBackup = zip("readme.txt" to "hello")
        val notBackupError = assertThrows(SaeidPImportException::class.java) { SaeidPZipBackup(notBackup).use { } }
        assertEquals(SaeidPImportError.NOT_A_SAEIDP_BACKUP, notBackupError.error)

        val garbage = File(tempDir.toFile(), "garbage.zip").apply { writeText("not a zip") }
        val garbageError = assertThrows(SaeidPImportException::class.java) { SaeidPZipBackup(garbage).use { } }
        assertEquals(SaeidPImportError.NOT_A_SAEIDP_BACKUP, garbageError.error)
    }

    // ---------------------------------------------------------------- schema reading & mapping

    @Test
    fun subItemsAreReadWithCategoryAndUnixTimes() {
        val data = sampleData()
        assertEquals(listOf("sub-a", "sub-b", "sub-g"), data.subs.map { it.id })

        val a = data.subs[0]
        assertEquals("A", a.remarks)
        assertEquals("https://a.example/sub", a.url)
        assertEquals("UA-A", a.userAgent)
        assertEquals("HK", a.filter)
        assertEquals(60L, a.autoUpdateIntervalMinutes)
        assertEquals(1_700_000_000_000L, a.updateTimeMillis)
        assertEquals("Work", a.categoryName)
        assertTrue(a.enabled)

        val b = data.subs[1]
        assertFalse(b.enabled)
        assertEquals(0L, b.autoUpdateIntervalMinutes) // 0 = never auto-update in SaeidP; a missing column is null
        assertTrue(b.isGroup.not())

        val g = data.subs[2]
        assertTrue(g.isGroup)
        assertEquals("", g.url)
    }

    @Test
    fun vlessProfileMapsEveryTransfersAndPresetField() {
        val data = sampleData()
        val mapped = data.profiles.first { it.indexId == "a1" }
        val p = mapped.profile
        assertEquals(EConfigType.VLESS, p.configType)
        assertEquals("sub-a", mapped.subId)
        assertEquals("vless-a1", p.remarks)
        assertEquals("a1.example.com", p.server)
        assertEquals("443", p.serverPort)
        assertEquals("uuid-a1", p.password)
        assertEquals("none", p.method)
        assertEquals("xtls-rprx-vision", p.flow)
        assertEquals("tcp", p.network)
        assertEquals("none", p.headerType)
        assertEquals("cdn.example.com", p.host)
        assertEquals("/ws", p.path)
        assertEquals("reality", p.security)
        assertEquals("www.google.com", p.sni)
        assertEquals("h2,http/1.1", p.alpn)
        assertEquals("TLS_AES_128_GCM_SHA256", p.cipherSuites)
        assertEquals("X25519", p.curvePreferences)
        assertEquals(true, p.enableSessionResumption)
        assertEquals(false, p.insecure)
        assertEquals("chrome", p.fingerPrint)
        assertEquals("pub-a1", p.publicKey)
        assertEquals("sid-a1", p.shortId)
        assertEquals("/spx", p.spiderX)
        assertEquals("Decoy222.auto.chatgpt.com", p.dialMode)
        assertEquals(30000, p.tcpUserTimeout)
        assertEquals("ForceIPv4v6", p.targetStrategy)
        assertEquals("""{"tcp":[]}""", p.finalMask)
        assertEquals(true, p.muxEnabled)
        assertEquals(8, p.muxMaxInnerConns)
        assertEquals(16, p.muxXudpMaxInnerConns)
        assertEquals("allow", p.muxXudpProxyUDP443)
        assertEquals(3, p.muxMaxReuseTimes)
        assertEquals(4, p.muxXudpMaxReuseTimes)

        assertEquals(true, p.cfDialModeEnabled)
        assertEquals("IPV4_DECOY", p.cfDialModeMode)
        assertEquals("188.114.99.0", p.cfDialModeIpv4)
        assertEquals("chatgpt.com", p.cfDialModeDomain)
        assertEquals("PROFILE", p.cfDialModeSource)
        assertNotNull(p.cfDialModeOriginal)
        assertEquals("orig.example.com", p.cfDialModeOriginal?.server)
        assertEquals("orig-dm", p.cfDialModeOriginal?.dialMode)
        assertEquals("", p.cfDialModeOriginal?.finalMask)
        assertNull(p.cfDialModeOriginal?.echConfigList)
        assertEquals("chrome", p.cfDialModeOriginal?.fingerPrint)
    }

    @Test
    fun otherProtocolsAreMapped() {
        val byIndex = sampleData().profiles.associateBy { it.indexId }

        byIndex["a2"]!!.profile.let { vmess ->
            assertEquals(EConfigType.VMESS, vmess.configType)
            assertEquals("aes-128-gcm", vmess.method)
            assertEquals("ws", vmess.network)
            assertEquals("tls", vmess.security)
            assertEquals("/vm", vmess.path)
            assertEquals("a2.example.com", vmess.host)
        }

        byIndex["b1"]!!.profile.let { hy2 ->
            assertEquals(EConfigType.HYSTERIA2, hy2.configType)
            assertEquals("hysteria", hy2.network)
            assertEquals("tls", hy2.security)
            assertEquals("gecko", hy2.obfs)
            assertEquals("salam", hy2.obfsPassword)
            assertEquals("20000-30000", hy2.portHopping)
            assertEquals("30", hy2.portHoppingInterval)
            assertEquals("50mbps", hy2.bandwidthUp)
            assertEquals("100mbps", hy2.bandwidthDown)
            assertEquals("certsha-b1", hy2.pinnedCA256)
            assertEquals(true, hy2.insecure)
        }

        byIndex["b2"]!!.profile.let { wg ->
            assertEquals(EConfigType.WIREGUARD, wg.configType)
            assertEquals("wg-private", wg.secretKey)
            assertEquals("wg-public", wg.publicKey)
            assertEquals("wg-psk", wg.preSharedKey)
            assertEquals("172.16.0.2/32", wg.localAddress)
            assertEquals("1,2,3", wg.reserved)
            assertEquals(1380, wg.mtu)
            assertEquals("1.1.1.1", wg.remoteDNS)
        }

        byIndex["b3"]!!.profile.let { ss ->
            assertEquals(EConfigType.SHADOWSOCKS, ss.configType)
            assertEquals("aes-256-gcm", ss.method)
            assertEquals("ss-pw", ss.password)
        }

        byIndex["b4"]!!.profile.let { socks ->
            assertEquals(EConfigType.SOCKS, socks.configType)
            assertEquals("su", socks.username)
            assertEquals("sp", socks.password)
        }

        byIndex["b5"]!!.profile.let { http ->
            assertEquals(EConfigType.HTTP, http.configType)
            assertEquals("hu", http.username)
            assertEquals("hp", http.password)
        }

        byIndex["b6"]!!.profile.let { trojan ->
            assertEquals(EConfigType.TROJAN, trojan.configType)
            assertEquals("tj-pw", trojan.password)
            assertEquals("tls", trojan.security)
        }

        byIndex["g1"]!!.let { custom ->
            assertEquals(EConfigType.CUSTOM, custom.profile.configType)
            assertEquals("custom-g1", custom.profile.remarks)
            assertEquals("198.51.100.7", custom.profile.server)
            assertEquals("8443", custom.profile.serverPort)
            assertNotNull(custom.rawConfig)
            assertSameJson(customJson, custom.rawConfig)
        }

        byIndex["g2"]!!.profile.let { aether ->
            assertEquals(EConfigType.AETHER, aether.configType)
            assertEquals("162.159.192.1", aether.server)
            assertEquals("2408", aether.serverPort)
            assertEquals("masque", aether.aetherProtocol)
            assertEquals("h3", aether.aetherTransport)
            assertEquals("balanced", aether.aetherScanMode)
            assertEquals(true, aether.aetherEch)
            assertEquals("1.1.1.1", aether.aetherDns)
            assertEquals("DE", aether.aetherExitLoc)
            assertEquals("chain", aether.aetherPsiphon)
            assertEquals("auto", aether.aetherPsiphonMode)
            assertEquals("us", aether.aetherPsiphonRegion)
            assertEquals("own", aether.aetherTorBridges)
            assertEquals("obfs4 line", aether.aetherTorBridgeLines)
            assertEquals("de", aether.aetherHandshakeVia)
        }

        byIndex["g3"]!!.profile.let { masque ->
            assertEquals(EConfigType.MASQUE, masque.configType)
            assertEquals("masque", masque.network)
            assertEquals("tls", masque.security)
            assertEquals("h3", masque.alpn)
            assertEquals("warp-private", masque.secretKey)
            assertEquals("warp-pub", masque.publicKey)
            assertEquals("172.16.0.2/32,2606:4700::2/128", masque.localAddress)
            assertEquals("/mp", masque.path)
            assertEquals("""{"X-Test":"yes","Authorization":"Bearer t"}""", masque.headers)
        }

        assertEquals("", byIndex["u1"]!!.subId) // a Subid without a SubItem row falls into Ungrouped
    }

    @Test
    fun unsupportedAndInvalidRowsAreSkippedAndCounted() {
        val data = sampleData()
        val skipped = data.skipped.associateBy { it.indexId }
        assertEquals("TUIC", skipped["a-skip"]!!.kind)
        assertEquals("TUIC", skipped["a-naive2"]!!.kind)
        assertEquals("Naive", skipped["a-naive"]!!.kind)
        assertEquals("VLESS", skipped["a-bad"]!!.kind) // missing password
        assertEquals("Custom", skipped["g-bad"]!!.kind) // file not found
        assertEquals("Custom", skipped["g-mihomo"]!!.kind) // another core

        val preview = SaeidPBackupImporter.preview(data)
        assertEquals(2, preview.skippedByKind["TUIC"])
        assertEquals(1, preview.skippedByKind["Naive"])
        assertEquals(2, preview.skippedByKind["Custom"])
        assertEquals(1, preview.skippedByKind["VLESS"])
        assertEquals(6, preview.skippedProfiles)
        assertEquals(1, preview.aetherProfiles)
        assertEquals(1, preview.customProfiles)
        assertEquals(1, preview.customFileCount)
        assertEquals(listOf("aether-masque.toml", "aether.toml"), preview.aetherKeyFiles)
    }

    @Test
    fun unknownAndMissingColumnsAreTolerated() {
        val row = SaeidPRow(mapOf("ConfigType" to 5, "Address" to "x.example.com", "Port" to 443, "Password" to "u", "Whatever" to 1))
        val outcome = SaeidPProfileMapper.map(row, { null })
        assertTrue(outcome is SaeidPProfileMapper.Outcome.Mapped)
        val profile = (outcome as SaeidPProfileMapper.Outcome.Mapped).profile
        assertEquals("tcp", profile.network)
        assertEquals("none", profile.method)
        assertEquals("", profile.remarks)
    }

    @Test
    fun routingRulesAndDirectExceptionsAreMapped() {
        val data = sampleData()
        assertEquals("SaeidP ایران مستقیم (Iran preset)", data.routingSourceName)
        // 3 routing rules (udp443 block, torrent direct, Iran domains, Iran IP = 4) + 1 final catch-all;
        // the DNS rule (ruleType 2) is left out and the old catch-all is folded into the final rule.
        assertEquals(5, data.routingRules.size)
        val rules = data.routingRules
        assertEquals("block", rules[0].outboundTag)
        assertEquals("443", rules[0].port)
        assertEquals("udp", rules[0].network)
        assertEquals(listOf("bittorrent"), rules[1].protocol)
        assertEquals(listOf("domain:ir", "geosite:category-ir"), rules[2].domain)
        assertEquals(listOf("geoip:ir"), rules[3].ip)
        val final = rules.last()
        assertTrue(isCatchAllRule(final))
        assertEquals("proxy", final.outboundTag)
        assertEquals("Proxy rest", final.remarks)
        assertTrue(rules.none { it.outboundTag == "dns-out" })

        assertEquals(listOf("example.com", "geoip:ir"), data.directExceptions)
        assertEquals(1, data.directExceptionsInvalid)
        assertTrue(data.directExceptionsPresent)
        assertTrue(data.directExceptionsEnabled)
    }

    @Test
    fun iranPresetModeFollowsSaeidPConfigAndRouting() {
        val data = sampleData()
        assertTrue(data.iranPresetPresent)
        assertEquals("iran", data.iranPresetTargetMode)

        val tables = mapOf(
            "SubItem" to emptyList(),
            "ProfileItem" to emptyList(),
            "RoutingItem" to listOf(
                SaeidPRow(
                    mapOf(
                        "Id" to "r-global", "Remarks" to SaeidPBackupParser.GLOBAL_ROUTING_REMARKS,
                        "IsActive" to true, "Enabled" to true,
                        "RuleSet" to """[{"outboundTag":"direct","ip":["geoip:private"]}]""",
                        "FinalOutboundTag" to "proxy"
                    )
                )
            ),
        )
        val off = SaeidPBackupParser.parse(
            FakeSource(
                tables,
                """{"SmartItem":{"IranPresetEnabled":false},"DirectExceptionsItem":{"Enabled":false,"Entries":[]}}"""
            )
        )
        assertTrue(off.iranPresetPresent)
        assertEquals("global", off.iranPresetTargetMode)
        assertFalse(off.directExceptionsEnabled)
        assertEquals(2, off.routingRules.size) // one rule + final catch-all

        val noSmart = SaeidPBackupParser.parse(FakeSource(tables, """{"Layer":1}"""))
        assertFalse(noSmart.iranPresetPresent)
        assertNull(noSmart.iranPresetTargetMode)
        assertFalse(noSmart.directExceptionsPresent)
    }

    @Test
    fun previewCountsGroupsUngroupedAndSections() {
        val preview = SaeidPBackupImporter.preview(sampleData())
        assertEquals(3, preview.subscriptionCount)
        // groups: sub-a (2 supported + 4 skipped = 6), sub-b (6 supported), sub-g (3 supported + 2 skipped = 5), ungrouped (1)
        val groups = preview.groups.associateBy { it.subId }
        assertEquals(2, groups["sub-a"]!!.supportedProfiles)
        assertEquals(4, groups["sub-a"]!!.skippedProfiles)
        assertEquals(5, groups["sub-g"]!!.totalProfiles)
        assertEquals(1, groups[null]!!.supportedProfiles)
        assertEquals("A", groups["sub-a"]!!.label)
        assertNull(groups[null]!!.label)

        assertEquals(preview.supportedProfiles + preview.skippedProfiles, preview.totalProfiles)
        assertEquals(5, preview.routingRuleCount)
        assertEquals(2, preview.directExceptionCount)
        assertTrue(preview.iranPresetPresent)
        assertEquals("iran", preview.iranPresetTargetMode)
    }

    // ---------------------------------------------------------------- Merge / Replace

    private fun existingStore(): FakeStore = FakeStore().apply {
        subs["sub-a-existing"] = SubscriptionItem(
            remarks = "Old A", url = "https://a.example/sub", autoUpdate = false, updateInterval = 1440
        )
        profiles["pa-match"] = ProfileItem.create(EConfigType.VLESS).apply {
            subscriptionId = "sub-a-existing"
            remarks = "old-a1"
            server = "a1.example.com"
            serverPort = "443"
            password = "uuid-a1"
            network = "tcp"
            sni = "www.google.com"
            psiphonChainEnabled = true
            psiphonChainRegion = "de"
            addedTime = 111L
        }
        profiles["pa-old"] = ProfileItem.create(EConfigType.VLESS).apply {
            subscriptionId = "sub-a-existing"
            remarks = "old-other"
            server = "old.example.com"
            serverPort = "443"
            password = "old-uuid"
            network = "tcp"
        }
        subs["sub-other"] = SubscriptionItem(remarks = "Other", url = "https://other.example/sub")
        profiles["po-1"] = ProfileItem.create(EConfigType.VLESS).apply {
            subscriptionId = "sub-other"
            remarks = "other-1"
            server = "other.example.com"
            serverPort = "443"
            password = "other-uuid"
            network = "tcp"
        }
        profiles["pu-old"] = ProfileItem.create(EConfigType.VLESS).apply {
            subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID
            remarks = "phone-only"
            server = "phone.example.com"
            serverPort = "443"
            password = "phone-uuid"
            network = "tcp"
        }
        direct.add("existing.com")
        directEnabled = true
        rules.add(RulesetItem(id = "stored-1", remarks = "Existing", outboundTag = "direct", domain = listOf("existing.com"), enabled = true))
        rules.add(RulesetItem(id = "stored-final", remarks = "Proxy rest", outboundTag = "proxy", port = "0-65535", enabled = true))
        iranMode = "own"
        keyFiles["aether.toml"] = "phone-key".toByteArray()
    }

    @Test
    fun mergeAllUpdatesMatchingItemsAndLeavesOtherGroupsUntouched() {
        val data = sampleData()
        val store = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(), // All, Merge, all sections
            store,
            newId = run {
                var n = 0
                { "new-${++n}" }
            },
            now = 1000L,
        )

        assertEquals("backup", store.events.first()) // safety snapshot before any write
        assertEquals("cache/backup/safety.zip", result.safetyBackupPath)

        // existing subscription updated in place, matched by URL; new ones created; unrelated untouched
        assertEquals(2, result.groupsCreated)
        assertEquals(1, result.groupsUpdated)
        val existingA = store.subs.getValue("sub-a-existing")
        assertEquals("A", existingA.remarks)
        assertEquals("UA-A", existingA.userAgent)
        assertEquals("HK", existingA.filter)
        assertEquals(true, existingA.enabled)
        assertEquals(true, existingA.autoUpdate)
        assertEquals(60L, existingA.updateInterval)
        assertEquals("Work", existingA.category)
        assertEquals("Other", store.subs.getValue("sub-other").remarks)
        assertEquals("https://other.example/sub", store.subs.getValue("sub-other").url)

        val createdB = store.subs.entries.first { it.value.url == "https://b.example/sub" }
        assertEquals("B", createdB.value.remarks)
        assertEquals(false, createdB.value.enabled)
        assertEquals(false, createdB.value.autoUpdate) // AutoUpdateInterval 0
        assertEquals(1440L, createdB.value.updateInterval)
        val createdG = store.subs.entries.first { it.value.remarks == "My Group" }
        assertEquals("", createdG.value.url)

        // matched profile updated on its old guid, Android-only chain setting kept
        val matched = store.profiles.getValue("pa-match")
        assertEquals("vless-a1", matched.remarks)
        assertEquals("sub-a-existing", matched.subscriptionId)
        assertEquals("xtls-rprx-vision", matched.flow)
        assertEquals("www.google.com", matched.sni)
        assertEquals(true, matched.psiphonChainEnabled)
        assertEquals("de", matched.psiphonChainRegion)
        assertEquals(111L, matched.addedTime)
        // the old unmatched profile stays in Merge
        assertTrue("pa-old" in store.profiles)
        // new profiles of A added under the existing subscription
        val aProfiles = store.listProfiles("sub-a-existing").map { it.profile.remarks }.toSet()
        assertTrue("vmess-a2" in aProfiles)
        assertEquals(3, aProfiles.size) // pa-old + vless-a1 + vmess-a2
        // other group untouched
        assertEquals("other-1", store.profiles.getValue("po-1").remarks)
        assertEquals(1, store.listProfiles("sub-other").size)
        // ungrouped merged into DEFAULT_SUBSCRIPTION_ID without wiping the phone-only config
        val defaultProfiles = store.profiles.values.filter { it.subscriptionId == AppConfig.DEFAULT_SUBSCRIPTION_ID }
        assertEquals(setOf("phone-only", "ungrouped-u1"), defaultProfiles.map { it.remarks }.toSet())
        // custom raw config stored with the profile
        val customEntry = store.profiles.entries.first { it.value.configType == EConfigType.CUSTOM }
        assertSameJson(customJson, store.raws[customEntry.key])

        // counts
        assertEquals(11, result.profilesAdded) // a2, b1..b6 (6), g1..g3 (3), u1
        assertEquals(6, result.profilesSkipped)
        assertEquals(1, result.profilesUpdated)
        assertEquals(0, result.profilesRemoved)

        // routing: stored rule stays, imported rules inserted before the stored final catch-all, no second catch-all
        val rules = store.rules
        assertEquals("Existing", rules.first().remarks)
        assertEquals(1, rules.count(::isCatchAllRule))
        assertEquals("stored-final", rules.last().id)
        assertEquals("Proxy rest", rules.last().remarks)
        assertTrue(rules.any { it.domain?.contains("domain:ir") == true })
        assertTrue(rules.any { it.outboundTag == "block" && it.port == "443" })
        assertTrue(rules.any { it.outboundTag == "dns-out" }.not())
        assertEquals(4, result.routingRulesAdded)
        assertEquals(5, result.routingRulesImported)

        // Own List merged and kept on
        assertEquals(listOf("existing.com", "example.com", "geoip:ir"), store.direct)
        assertEquals(true, store.directEnabled)
        // Iran preset mode applied
        assertEquals("iran", store.iranMode)
        assertEquals("iran", result.iranPresetMode)
        // Aether keys: existing kept, missing copied
        assertEquals("phone-key", String(store.keyFiles.getValue("aether.toml")))
        assertEquals("m-key", String(store.keyFiles.getValue("aether-masque.toml")))
        assertEquals(1, result.aetherKeyFilesCopied)
        assertEquals(1, result.aetherKeyFilesKept)
        assertFalse("psiphon-servers.txt" in store.keyFiles)
    }

    @Test
    fun mergeSingleGroupOnlyTouchesThatGroup() {
        val data = sampleData()
        val store = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(scope = SaeidPImportScope.Group("sub-a")),
            store,
            newId = { "g-${System.nanoTime()}" },
        )
        // B and Ungrouped untouched
        assertTrue(store.listProfiles("sub-other").single().profile.remarks == "other-1")
        assertTrue(store.profiles.values.any { it.remarks == "phone-only" })
        assertFalse(store.profiles.values.any { it.remarks == "ungrouped-u1" })
        assertFalse(store.profiles.values.any { it.remarks == "hy2-b1" })
        assertEquals(2, store.subs.size) // no new subscriptions created
        assertEquals(1, result.groupsUpdated)
        assertEquals(0, result.groupsCreated)
        assertEquals(1, result.profilesUpdated)
        assertTrue(store.profiles.values.any { it.remarks == "vmess-a2" })
        // routing/direct/iran are global sections and still applied
        assertEquals("iran", store.iranMode)
        assertTrue(store.direct.contains("example.com"))
    }

    @Test
    fun replaceSingleGroupSwapsItsProfilesAndLeavesOthersAlone() {
        val data = sampleData()
        val store = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(scope = SaeidPImportScope.Group("sub-a"), mode = SaeidPImportMode.REPLACE),
            store,
            newId = run { var n = 0; { "r-${++n}" } },
        )
        assertFalse("pa-match" in store.profiles)
        assertFalse("pa-old" in store.profiles)
        val aProfiles = store.listProfiles("sub-a-existing").map { it.profile.remarks }.toSet()
        assertEquals(setOf("vless-a1", "vmess-a2"), aProfiles)
        assertEquals(2, result.profilesRemoved)
        assertEquals(2, result.profilesAdded)
        assertEquals(0, result.profilesUpdated)
        // other groups and ungrouped intact
        assertTrue("po-1" in store.profiles)
        assertTrue("pu-old" in store.profiles)
        // single-group Replace never overwrites the phone's existing Aether keys: missing only
        assertEquals("phone-key", String(store.keyFiles.getValue("aether.toml")))
        assertEquals(1, result.aetherKeyFilesCopied)
        assertEquals(1, result.aetherKeyFilesKept)
    }

    @Test
    fun replaceAllReplacesImportedSectionsButNotUnrelatedGroups() {
        val data = sampleData()
        val store = existingStore()
        store.rules.add(0, RulesetItem(id = "locked-1", remarks = "Locked", outboundTag = "direct", domain = listOf("locked.com"), enabled = true, locked = true))
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(scope = SaeidPImportScope.All, mode = SaeidPImportMode.REPLACE),
            store,
            newId = run { var n = 0; { "x-${++n}" } },
        )
        // A's profiles replaced, B and G created
        val aRemarks = store.listProfiles("sub-a-existing").map { it.profile.remarks }.toSet()
        assertEquals(setOf("vless-a1", "vmess-a2"), aRemarks)
        assertEquals(2, result.groupsCreated)
        assertEquals(1, result.groupsUpdated)
        // unrelated group and its profile are not in the backup and stay
        assertEquals("other-1", store.profiles.getValue("po-1").remarks)
        assertEquals("Other", store.subs.getValue("sub-other").remarks)
        // ungrouped replaced
        val defaultProfiles = store.profiles.values.filter { it.subscriptionId == AppConfig.DEFAULT_SUBSCRIPTION_ID }
        assertEquals(setOf("ungrouped-u1"), defaultProfiles.map { it.remarks }.toSet())
        assertFalse("pu-old" in store.profiles)
        assertEquals(3, result.profilesRemoved) // pa-match, pa-old, pu-old

        // routing replaced: locked kept first, imported fresh ids, one catch-all last
        assertEquals("locked-1", store.rules.first().id)
        assertEquals(1, store.rules.count { it.id == "locked-1" })
        assertFalse(store.rules.any { it.id == "stored-1" })
        assertEquals(1, store.rules.count(::isCatchAllRule))
        assertEquals(6, store.rules.size) // locked + 4 imported body + final
        assertTrue(store.rules.subList(1, store.rules.size).all { it.id.startsWith("x-") })
        // direct exceptions replaced (and kept on)
        assertEquals(listOf("example.com", "geoip:ir"), store.direct)
        assertEquals(true, store.directEnabled)
        // Aether keys swapped with the backup's
        assertEquals("wg-key", String(store.keyFiles.getValue("aether.toml")))
        assertEquals("m-key", String(store.keyFiles.getValue("aether-masque.toml")))
        assertEquals(2, result.aetherKeyFilesCopied)
        assertEquals(0, result.aetherKeyFilesKept)
        assertEquals("iran", store.iranMode)
    }

    @Test
    fun replaceUngroupedOnlyTouchesTheDefaultSubscription() {
        val data = sampleData()
        val store = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(scope = SaeidPImportScope.Ungrouped, mode = SaeidPImportMode.REPLACE),
            store,
            newId = { "u-new" },
        )
        val defaultProfiles = store.profiles.values.filter { it.subscriptionId == AppConfig.DEFAULT_SUBSCRIPTION_ID }
        assertEquals(setOf("ungrouped-u1"), defaultProfiles.map { it.remarks }.toSet())
        assertTrue("pa-match" in store.profiles)
        assertTrue("po-1" in store.profiles)
        assertEquals(1, result.profilesRemoved)
        assertEquals(1, result.profilesAdded)
        assertEquals(0, result.groupsCreated + result.groupsUpdated)
        // subsection check: direct/routing/iran still applied for scope Ungrouped (they are global)
        assertEquals("iran", store.iranMode)
    }

    @Test
    fun sectionCheckboxesLimitWhatIsApplied() {
        val data = sampleData()
        val onlySettings = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(
                subscriptionsAndProfiles = false,
                routingAndDirect = true,
                iranPreset = false,
            ),
            onlySettings,
            newId = { "n" },
        )
        // no subscription/profile write at all
        assertTrue(onlySettings.events.none { it.startsWith("sub:") || it.startsWith("profile:") || it.startsWith("delete:") || it.startsWith("key:") })
        assertEquals(0, result.groupsCreated + result.groupsUpdated + result.profilesAdded + result.profilesUpdated)
        assertEquals(0, result.profilesSkipped)
        assertFalse(result.iranPresetApplied)
        assertEquals("own", onlySettings.iranMode)
        assertEquals(4, result.routingRulesAdded)
        assertTrue(onlySettings.direct.contains("example.com"))

        val onlySubs = existingStore()
        val subsResult = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(
                subscriptionsAndProfiles = true,
                routingAndDirect = false,
                iranPreset = false,
            ),
            onlySubs,
            newId = run { var n = 0; { "s-${++n}" } },
        )
        assertTrue(onlySubs.events.none { it == "direct" || it == "rules" || it == "iran" })
        assertEquals(listOf("existing.com"), onlySubs.direct)
        assertEquals(2, onlySubs.rules.size)
        assertFalse(subsResult.iranPresetApplied)
        assertTrue(subsResult.profilesAdded > 0)
    }

    @Test
    fun safetyBackupFailureAbortsWithZeroWrites() {
        val data = sampleData()
        val store = existingStore()
        store.backupResult = null
        val error = assertThrows(SaeidPImportException::class.java) {
            SaeidPBackupImporter.apply(data, SaeidPImportSelection(), store)
        }
        assertEquals(SaeidPImportError.SAFETY_BACKUP_FAILED, error.error)
        assertEquals(listOf("backup"), store.events)
        assertEquals("Other", store.subs.getValue("sub-other").remarks)
        assertEquals("own", store.iranMode)
    }

    @Test
    fun nothingSelectedDoesNothing() {
        val data = sampleData()
        val store = existingStore()
        val result = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(subscriptionsAndProfiles = false, routingAndDirect = false, iranPreset = false),
            store,
        )
        assertTrue(store.events.isEmpty())
        assertNull(result.safetyBackupPath)
        assertEquals(0, result.profilesAdded + result.routingRulesAdded + result.directExceptionsImported)
    }

    @Test
    fun skippedProfilesAreCountedInTheResultForTheScope() {
        val data = sampleData()
        val store = existingStore()
        val all = SaeidPBackupImporter.apply(data, SaeidPImportSelection(), store, newId = { "n" })
        assertEquals(6, all.profilesSkipped)

        val storeB = existingStore()
        val groupB = SaeidPBackupImporter.apply(
            data,
            SaeidPImportSelection(scope = SaeidPImportScope.Group("sub-b")),
            storeB,
            newId = { "n" },
        )
        assertEquals(0, groupB.profilesSkipped) // sub-b has no skipped rows
        assertTrue(storeB.profiles.values.none { it.remarks == "tuic-a" || it.remarks == "no-password" })
    }
}
