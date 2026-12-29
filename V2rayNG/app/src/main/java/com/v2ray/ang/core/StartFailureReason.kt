package com.v2ray.ang.core

import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg9: turns the raw message of a failed service start — an Xray configuration
 * rejection thrown by `CoreController.startLoop`, a bundled Psiphon client notice, etc. — into one
 * short, human-readable line for the main screen's error snackbar instead of the bare
 * "Failed to start service".
 *
 * Only the most specific part of a chained error is kept (Xray wraps causes with " > "), known Xray
 * messages are worded plainly, and anything that could be a credential is removed: UUIDs, quoted
 * values next to password/secret/token/key/id/auth/user, long hex strings, base64-like tokens and
 * URL query strings. Pure Kotlin (java.util.Locale only), unit-tested in StartFailureReasonTest.
 */
object StartFailureReason {

    /** Longest reason kept; longer messages end with "...". */
    const val MAX_CHARS = 180

    private val UUID = Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b")
    private val SECRET_PAIR = Regex(
        "(?i)\\b(password|passwd|pass|secret|token|api[_-]?key|private[_-]?key|public[_-]?key|auth|credential|user(name)?|uuid|id)\\b" +
            "\\s*[:=]\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;)}\\]]+)"
    )
    private val LONG_HEX = Regex("(?i)\\b[0-9a-f]{16,}\\b")
    // Requires a digit or a base64 punctuation so plain identifiers such as
    // RemoteServerListSignaturePublicKey (no digit) stay readable.
    private val LONG_TOKEN = Regex("\\b(?=[A-Za-z0-9+/_-]*[0-9+/=])[A-Za-z0-9+/_-]{24,}={0,2}\\b")
    private val URL_QUERY = Regex("(https?://[^\\s?#]+)\\?\\S*")
    private val QUOTED_MESSAGE = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val REMOVED_FEATURE = Regex("The feature (.+?) has been removed(?: and migrated to (.+?))?(?:[.,]|$)", RegexOption.IGNORE_CASE)
    private val CONFIG_FILE_LIST = Regex("\\[[^\\]]*config[^\\]]*]")

    /** One concise line for [raw], or "" when it carries nothing worth showing. */
    fun sanitize(raw: String?): String {
        var text = raw?.let(::collapse).orEmpty()
        if (text.isEmpty()) return ""

        // A Psiphon notice line (or a JSON error payload) wraps the message in "message":"...".
        QUOTED_MESSAGE.find(text)?.let { match ->
            val inner = collapse(match.groupValues[1].replace("\\\"", "\""))
            if (inner.isNotEmpty()) text = inner
        }

        // Xray chains its causes with " > "; the last part names the real refusal.
        text = text.split(" > ").lastOrNull { it.isNotBlank() } ?: text
        text = stripPrefixes(text)
        text = CONFIG_FILE_LIST.replace(text, "").trim()

        if (text.equals("Core failed to start", ignoreCase = true) || text.equals("core failed to start", ignoreCase = true)) {
            return "Xray core failed to start"
        }

        REMOVED_FEATURE.find(text)?.let { match ->
            val feature = collapse(match.groupValues[1]).trim()
            return finish("Xray rejected $feature: no longer supported")
        }

        val lower = text.lowercase(Locale.ROOT)
        when {
            "address already in use" in lower || "bind: address already in use" in lower ->
                return finish("A local port is already in use")
            "permission denied" in lower ->
                return finish("Permission denied")
            "no such file or directory" in lower ->
                return finish("A required file is missing")
            "out of memory" in lower ->
                return finish("Not enough memory to start the core")
        }

        text = text.replace(UUID, "[redacted]")
        text = text.replace(URL_QUERY, "$1")
        text = text.replace(SECRET_PAIR, "$1: [redacted]")
        text = text.replace(LONG_HEX, "[redacted]")
        text = text.replace(LONG_TOKEN, "[redacted]")
        return finish(text)
    }

    private fun stripPrefixes(input: String): String {
        var text = input.trim()
        val prefixes = listOf(
            "config error:",
            "core init failed:",
            "startup failed:",
            "common/errors:",
            "infra/conf:",
            "errors:",
            "errors.go:",
            "failed to load config files:",
        )
        var changed = true
        while (changed) {
            changed = false
            for (prefix in prefixes) {
                if (text.startsWith(prefix, ignoreCase = true)) {
                    text = text.substring(prefix.length).trim()
                    changed = true
                }
            }
        }
        return text
    }

    private fun finish(text: String): String {
        val cleaned = collapse(text).trim('.', ' ')
        if (cleaned.isEmpty()) return ""
        return if (cleaned.length <= MAX_CHARS) cleaned else cleaned.take(MAX_CHARS - 3).trimEnd() + "..."
    }

    private fun collapse(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}
