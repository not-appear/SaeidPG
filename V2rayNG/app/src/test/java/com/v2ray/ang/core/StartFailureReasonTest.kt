package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg9: the sanitized, concise start-failure reason shown on the main screen instead
 * of the bare "Failed to start service" (no keys/UUIDs/tokens), and the wiring that carries it.
 */
class StartFailureReasonTest {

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
    fun xrayRemovedFeatureErrorBecomesOnePlainConciseLine() {
        val raw = "config error: main: failed to load config files: [config.json] > infra/conf: " +
            "failed to build outbound config with tag psiphon-chain > infra/conf: failed to build " +
            "outbound handler for protocol socks > common/errors: The feature SOCKS outbound " +
            "\"settings.servers\" has been removed and migrated to flat \"settings\" (\"address\", \"port\", " +
            "... directly in \"settings\"). Please update your config(s) according to release note and documentation."
        val reason = StartFailureReason.sanitize(raw)
        assertEquals("Xray rejected SOCKS outbound \"settings.servers\": no longer supported", reason)
        assertTrue(reason.length < StartFailureReason.MAX_CHARS)
        assertFalse("failed to load config files" in reason)
    }

    @Test
    fun uuidsPasswordsTokensAndQueryStringsAreRemoved() {
        val uuid = "11111111-2222-3333-4444-555555555555"
        val hex = "abcdef0123456789abcdef0123456789"
        val base64Key = "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq/xvL9SBH"
        val raw = "invalid user id $uuid with password=hunter2 token: abc.def.ghi key=$base64Key " +
            "hex=$hex see https://example.com/api?access_token=SECRET123&x=1"
        val reason = StartFailureReason.sanitize(raw)
        for (secret in listOf(uuid, "hunter2", "abc.def.ghi", base64Key, hex, "SECRET123")) {
            assertFalse(secret in reason, "leaked $secret in: $reason")
        }
        assertTrue("[redacted]" in reason)
        assertTrue("https://example.com/api" in reason)
        assertEquals("password: [redacted]", reason.substringAfter("with ").substringBefore(" token"))
    }

    @Test
    fun knownWordingIsMappedToShortHumanLines() {
        assertEquals("Xray core failed to start", StartFailureReason.sanitize("Core failed to start"))
        assertEquals(
            "A local port is already in use",
            StartFailureReason.sanitize("startup failed: listen tcp 127.0.0.1:10808: bind: address already in use"),
        )
        assertEquals("Permission denied", StartFailureReason.sanitize("config error: open /x: permission denied"))
        assertEquals("A required file is missing", StartFailureReason.sanitize("open psiphon_servers.dat: no such file or directory"))
        assertEquals(
            "Psiphon client is not bundled in this build",
            StartFailureReason.sanitize("Psiphon client is not bundled in this build"),
        )
    }

    @Test
    fun psiphonNoticeJsonMessageIsExtractedAndSanitized() {
        val line = "2026-12-29T18:00:00Z Error {\"message\":\"error in init: invalid tunnel protocol " +
            "UNFRONTED-MEEK-HTTP-OSSH for user 11111111-2222-3333-4444-555555555555\"}"
        val reason = StartFailureReason.sanitize(line)
        assertTrue(reason.startsWith("error in init: invalid tunnel protocol UNFRONTED-MEEK-HTTP-OSSH"), reason)
        assertFalse("11111111-2222-3333-4444-555555555555" in reason)
        assertFalse("2026-12-29T18:00:00Z" in reason)
    }

    @Test
    fun blankAndOverlongMessagesAreHandled() {
        assertEquals("", StartFailureReason.sanitize(null))
        assertEquals("", StartFailureReason.sanitize("   "))
        val long = "failed to do something " + "x".repeat(400)
        val reason = StartFailureReason.sanitize(long)
        assertEquals(StartFailureReason.MAX_CHARS, reason.length)
        assertTrue(reason.endsWith("..."))
    }

    @Test
    fun coreServiceAndMainScreenCarryTheSanitizedReason() {
        val service = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        assertTrue(service.contains("StartFailureReason.sanitize(e.message)"))
        assertTrue(service.contains("userFacingReason(service, e)"))
        assertTrue(service.contains("psiphonChainFailureMessage(service, e)"))
        assertTrue(service.contains("R.string.start_failure_detail"))
        assertTrue(service.contains("R.string.psiphon_chain_failed_detail"))
        assertTrue(service.contains("R.string.core_failed_to_start"))

        val viewModel = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(viewModel.contains("event.message?.trim()"))
        assertTrue(viewModel.contains("toastError(reason)"))
        // The bare generic line is still the fallback when nothing specific is known.
        assertTrue(viewModel.contains("toastError(R.string.toast_services_failure)"))

        val strings = source("res/values/strings.xml")
        assertTrue(strings.contains("<string name=\"start_failure_detail\">Could not start: %1\$s</string>"))
        assertTrue(strings.contains("<string name=\"psiphon_chain_failed_detail\">Psiphon chain could not start: %1\$s</string>"))
        assertTrue(strings.contains("<string name=\"core_failed_to_start\">Xray core failed to start</string>"))
    }

    @Test
    fun errorSnackbarIsFullyOpaqueDarkRed() {
        val notification = source("java/com/v2ray/ang/ui/mobile/compose/AppNotification.kt")
        val match = Regex("notificationErrorBg\\s*=\\s*Color\\(0x([0-9A-Fa-f]{8})\\)").find(notification)
        assertTrue(match != null, "notificationErrorBg colour literal")
        val argb = match!!.groupValues[1].uppercase()
        assertEquals("FF", argb.substring(0, 2), "error snackbar must be fully opaque (alpha FF)")
        val r = argb.substring(2, 4).toInt(16)
        val g = argb.substring(4, 6).toInt(16)
        val b = argb.substring(6, 8).toInt(16)
        assertTrue(r > g && r > b, "error snackbar is a red surface")
        assertTrue(r in 0x70..0xE0 && g < 0x40 && b < 0x40, "solid dark red, not bright scarlet")
        assertFalse("0xD9D50000" in notification, "the old semi-transparent red is gone")
    }
}
