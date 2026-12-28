package com.v2ray.ang.fmt

import com.google.gson.JsonParser
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.Base64Util
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomConfigImportTest {

    private fun success(result: CustomImportResult): CustomImportResult.Success {
        assertTrue(result is CustomImportResult.Success, "expected success, got $result")
        return result as CustomImportResult.Success
    }

    private fun failure(result: CustomImportResult): String {
        assertTrue(result is CustomImportResult.Failure, "expected failure, got $result")
        return (result as CustomImportResult.Failure).reason
    }

    // ---- full configurations -------------------------------------------------------------

    @Test
    fun fullConfigWithOnlyOutboundsIsAccepted() {
        // The old importer required inbounds + outbounds + routing all at once and showed a generic "Failure".
        val json = """
            {
              "remarks": "My custom",
              "outbounds": [
                {"tag": "proxy", "protocol": "vless", "settings": {"address": "203.0.113.7", "port": 443, "id": "11111111-2222-3333-4444-555555555555", "encryption": "none"}}
              ]
            }
        """.trimIndent()

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals(EConfigType.CUSTOM, parsed.profile.configType)
        assertEquals("My custom", parsed.profile.remarks)
        assertEquals("203.0.113.7", parsed.profile.server)
        assertEquals("443", parsed.profile.serverPort)
        assertTrue(parsed.rawConfig.contains("\"outbounds\""))
        assertEquals("proxy", JsonParser.parseString(parsed.rawConfig).asJsonObject
            .getAsJsonArray("outbounds")[0].asJsonObject.get("tag").asString)
    }

    @Test
    fun fullConfigWithInboundsAndRoutingStillWorks() {
        val json = """
            {
              "inbounds": [{"port": 10808, "listen": "127.0.0.1", "protocol": "socks", "settings": {"udp": true}}],
              "outbounds": [{"protocol": "trojan", "settings": {"address": "198.51.100.2", "port": 8443}}],
              "routing": {"domainStrategy": "AsIs", "rules": []}
            }
        """.trimIndent()

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals("198.51.100.2", parsed.profile.server)
        assertEquals("8443", parsed.profile.serverPort)
        assertTrue(parsed.profile.remarks.isNotBlank())
    }

    @Test
    fun bomCommentsZeroWidthAndTrailingCommasAreCleaned() {
        val json = "\uFEFF{\n" +
            "  // a comment with a URL https://example.com//keep\n" +
            "  /* block comment */\n" +
            "  \"remarks\": \"clean\u200Bme\",\n" +
            "  \"outbounds\": [\n" +
            "    {\n" +
            "      \"protocol\": \"vmess\",\n" +
            "      \"settings\": {\"address\": \"203.0.113.8\", \"port\": 80, \"note\": \"a//b /* not a comment */\",},\n" +
            "    },\n" +
            "  ],\n" +
            "}"

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals("cleanme", parsed.profile.remarks)
        assertEquals("203.0.113.8", parsed.profile.server)
        assertEquals("80", parsed.profile.serverPort)
        // The stored configuration must be valid strict JSON (comments and trailing commas removed) and keep the
        // comment-looking text that was inside a string.
        val stored = JsonParser.parseString(parsed.rawConfig).asJsonObject
        val note = stored.getAsJsonArray("outbounds")[0].asJsonObject
            .getAsJsonObject("settings").get("note").asString
        assertEquals("a//b /* not a comment */", note)
    }

    @Test
    fun arrayOfConfigsIsAccepted() {
        val json = """
            [
              {"remarks": "one", "outbounds": [{"protocol": "vless", "settings": {"address": "203.0.113.1", "port": 443}}]},
              {"remarks": "two", "outbounds": [{"protocol": "trojan", "settings": {"address": "203.0.113.2", "port": 8443}}]}
            ]
        """.trimIndent()

        val profiles = success(CustomConfigImport.parseAuto(json)).profiles

        assertEquals(2, profiles.size)
        assertEquals(listOf("one", "two"), profiles.map { it.profile.remarks })
        assertEquals(listOf("203.0.113.1", "203.0.113.2"), profiles.map { it.profile.server })
    }

    @Test
    fun legacyVnextAndServersOutboundsAreRead() {
        val vnext = """
            {"outbounds": [{"protocol": "vless", "settings": {"vnext": [{"address": "203.0.113.9", "port": 8443, "users": [{"id": "x"}]}]}}]}
        """.trimIndent()
        val servers = """
            {"outbounds": [{"protocol": "trojan", "settings": {"servers": [{"address": "203.0.113.10", "port": 2053}]}}]}
        """.trimIndent()

        assertEquals("203.0.113.9", success(CustomConfigImport.parseAuto(vnext)).profiles.single().profile.server)
        assertEquals("8443", success(CustomConfigImport.parseAuto(vnext)).profiles.single().profile.serverPort)
        assertEquals("203.0.113.10", success(CustomConfigImport.parseAuto(servers)).profiles.single().profile.server)
        assertEquals("2053", success(CustomConfigImport.parseAuto(servers)).profiles.single().profile.serverPort)
    }

    @Test
    fun singleOutboundIsImportedAsCustomOutboundTaggedProxy() {
        val json = """{"tag": "mine", "protocol": "vless", "settings": {"address": "203.0.113.5", "port": 443, "id": "x"}}"""

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals(EConfigType.CUSTOM_OUTBOUND, parsed.profile.configType)
        assertEquals("mine", parsed.profile.remarks)
        assertEquals("203.0.113.5", parsed.profile.server)
        assertEquals("443", parsed.profile.serverPort)
        val stored = JsonParser.parseString(parsed.rawConfig).asJsonObject
        assertEquals("proxy", stored.get("tag").asString)
        assertEquals("tag", stored.keySet().first())
    }

    @Test
    fun base64EncodedConfigIsAccepted() {
        val json = """{"remarks": "b64", "outbounds": [{"protocol": "socks", "settings": {"address": "203.0.113.6", "port": 1080}}]}"""
        val encoded = Base64Util.encode(json)

        val parsed = success(CustomConfigImport.parseAuto(encoded)).profiles.single()

        assertEquals("b64", parsed.profile.remarks)
        assertEquals("203.0.113.6", parsed.profile.server)
    }

    @Test
    fun wireguardEndpointInPeersIsRead() {
        val json = """{"outbounds": [{"protocol": "wireguard", "settings": {"peers": [{"endpoint": "engage.example.com:2408"}]}}]}"""

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals("engage.example.com", parsed.profile.server)
        assertEquals("2408", parsed.profile.serverPort)
    }

    @Test
    fun freedomOnlyConfigStillImportsWithDefaultRemarks() {
        val json = """{"outbounds": [{"protocol": "freedom", "settings": {}}]}"""

        val parsed = success(CustomConfigImport.parseAuto(json)).profiles.single()

        assertEquals(EConfigType.CUSTOM, parsed.profile.configType)
        assertEquals("Custom config", parsed.profile.remarks)
    }

    // ---- rejections with clear reasons ---------------------------------------------------

    @Test
    fun emptyOutboundsIsRejectedWithClearReason() {
        val reason = failure(CustomConfigImport.parseAuto("""{"outbounds": []}"""))
        assertTrue(reason.contains("no outbounds", ignoreCase = true), reason)
    }

    @Test
    fun missingOutboundsIsRejectedWithClearReason() {
        val reason = failure(CustomConfigImport.parseAuto("""{"inbounds": [], "routing": {}}"""))
        assertTrue(reason.contains("outbounds"), reason)
    }

    @Test
    fun missingProtocolInOutboundIsRejected() {
        val reason = failure(CustomConfigImport.parseAuto("""{"outbounds": [{"settings": {}}]}"""))
        assertTrue(reason.contains("protocol"), reason)
    }

    @Test
    fun unsupportedOutboundProtocolIsRejected() {
        val reason = failure(CustomConfigImport.parseAuto("""{"outbounds": [{"protocol": "openvpn", "settings": {}}]}"""))
        assertTrue(reason.contains("unsupported protocol", ignoreCase = true), reason)
        assertTrue(reason.contains("openvpn"), reason)
    }

    @Test
    fun invalidJsonReportsLineAndColumnWithoutLeakingSecrets() {
        val secret = "SECRET-UUID-1234-SHOULD-NOT-LEAK"
        val reason = failure(CustomConfigImport.parseAuto("{\n\"outbounds\": [\n{\"protocol\": \"vless\", \"settings\": {\"id\": \"$secret\"}"))

        assertTrue(reason.startsWith("Invalid JSON"), reason)
        assertTrue(reason.contains("line"), reason)
        assertFalse(reason.contains(secret), "reason leaked a secret: $reason")
    }

    @Test
    fun unsupportedLinkSchemeNamesOnlyTheScheme() {
        val reason = failure(CustomConfigImport.parseAuto("foo://super-secret-token-12345"))
        assertTrue(reason.contains("foo://"), reason)
        assertFalse(reason.contains("super-secret-token-12345"), reason)
    }

    @Test
    fun nonJsonTextGetsReadableReason() {
        val reason = failure(CustomConfigImport.parseAuto("hello world"))
        assertTrue(reason.contains("Not a valid", ignoreCase = true), reason)
    }

    @Test
    fun parseOutboundRejectsFullConfig() {
        val reason = failure(CustomConfigImport.parseOutbound("""{"outbounds": [{"protocol": "freedom"}]}"""))
        assertTrue(reason.contains("full configuration", ignoreCase = true), reason)
    }

    @Test
    fun parseFullConfigRejectsSingleOutbound() {
        val reason = failure(CustomConfigImport.parseFullConfig("""{"protocol": "vless", "settings": {}}"""))
        assertTrue(reason.contains("single outbound", ignoreCase = true), reason)
    }

    @Test
    fun parseFullConfigRejectsArray() {
        val reason = failure(CustomConfigImport.parseFullConfig("""[{"outbounds": [{"protocol": "freedom"}]}]"""))
        assertTrue(reason.contains("one configuration", ignoreCase = true), reason)
    }

    @Test
    fun parseOutboundRejectsUnsupportedProtocol() {
        val reason = failure(CustomConfigImport.parseOutbound("""{"protocol": "nope", "settings": {}}"""))
        assertTrue(reason.contains("Unsupported outbound protocol", ignoreCase = true), reason)
    }

    // ---- diagnosis and sanitising ---------------------------------------------------------

    @Test
    fun diagnoseEmptyTextIsReadable() {
        val reason = CustomConfigImport.diagnose("  \uFEFF ")
        assertTrue(reason.contains("empty", ignoreCase = true), reason)
    }

    @Test
    fun diagnoseSubscriptionLinkExplainsItIsAlreadyAdded() {
        val reason = CustomConfigImport.diagnose("https://example.com/sub/abcdef")
        assertTrue(reason.contains("already added", ignoreCase = true), reason)
    }

    @Test
    fun diagnoseKnownShareLinkSaysNoNewConfiguration() {
        val reason = CustomConfigImport.diagnose("vless://11111111-2222-3333-4444-555555555555@example.com:443?type=tcp#x")
        assertTrue(reason.contains("No new configuration", ignoreCase = true), reason)
        assertFalse(reason.contains("11111111-2222-3333-4444-555555555555"), reason)
    }

    @Test
    fun sanitizeForStoreKeepsCleanTextExactly() {
        val clean = """{"outbounds": []}"""
        assertEquals(clean, CustomConfigImport.sanitizeForStore(clean))
    }

    @Test
    fun sanitizeForStoreRemovesCommentsAndTrailingCommas() {
        val dirty = "{\n // c\n \"outbounds\": [\n {\"protocol\": \"freedom\"},\n ],\n}"
        val sanitized = CustomConfigImport.sanitizeForStore(dirty)
        assertFalse(sanitized.contains("//"))
        assertTrue(JsonParser.parseString(sanitized).isJsonObject)
    }
}
