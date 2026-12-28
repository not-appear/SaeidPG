package com.v2ray.ang.fmt

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.Base64Util
import com.v2ray.ang.util.JsonUtil

/** A parsed custom profile and the configuration stored with it. */
data class ParsedCustomProfile(val profile: ProfileItem, val rawConfig: String)

/** Outcome of reading a custom configuration or custom outbound. */
sealed interface CustomImportResult {
    data class Success(val profiles: List<ParsedCustomProfile>) : CustomImportResult
    data class Failure(val reason: String) : CustomImportResult
}

/**
 * SaeidPG: reads custom Xray/V2Ray configurations and single outbounds for import and editing.
 *
 * The importer used to require the text to contain "inbounds", "outbounds" and "routing" all at once, so a
 * perfectly valid configuration without a routing section (or a single outbound, or a JSON array of configs) was
 * silently rejected and the screen showed a generic "Failure". This reader parses the JSON itself, accepts UTF-8
 * BOM / zero-width marks, comments and trailing commas (which Xray itself would reject), validates the result, and
 * explains in plain words why a configuration was refused without ever echoing keys, tokens or credentials.
 */
object CustomConfigImport {

    /** Outbound protocols that actually carry a proxy connection. */
    val PROXY_PROTOCOLS: Set<String> = setOf(
        "vless", "vmess", "trojan", "shadowsocks", "socks", "http",
        "wireguard", "hysteria", "hysteria2", "masque",
    )

    /** Built-in Xray outbound protocols that never carry a proxy connection on their own. */
    val BUILTIN_PROTOCOLS: Set<String> = setOf("freedom", "blackhole", "dns", "loopback")

    /** Every outbound protocol the bundled core understands. */
    val KNOWN_PROTOCOLS: Set<String> = PROXY_PROTOCOLS + BUILTIN_PROTOCOLS

    private val LINE_COLUMN = Regex("""line\s+(\d+)\s+column\s+(\d+)""", RegexOption.IGNORE_CASE)
    private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.\-]*)://""")

    /** Reads whatever custom configuration text the user pasted: a full config, a list of configs or one outbound. */
    fun parseAuto(raw: String?): CustomImportResult {
        val cleaned = cleanText(raw ?: "")
        if (cleaned.isEmpty()) {
            return CustomImportResult.Failure("Nothing to import: the text is empty.")
        }
        val looksLikeJson = cleaned.startsWith("{") || cleaned.startsWith("[")
        if (!looksLikeJson) {
            if (!cleaned.contains("://")) {
                val decoded = Base64Util.decode(cleaned).trim()
                if (decoded.startsWith("{") || decoded.startsWith("[")) {
                    return parseAuto(decoded)
                }
            }
            // Some share messages have a caption before the JSON; try the JSON part when there is one.
            val firstBrace = cleaned.indexOf('{')
            val lastBrace = cleaned.lastIndexOf('}')
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                val candidate = cleaned.substring(firstBrace, lastBrace + 1).trim()
                if (candidate.startsWith("{") && candidate.endsWith("}")) {
                    val inner = parseAuto(candidate)
                    if (inner is CustomImportResult.Success) return inner
                    if (!cleaned.substring(0, firstBrace).contains("://")) return inner
                }
            }
            return CustomImportResult.Failure(describeNonJson(cleaned))
        }
        val (element, error) = parseElement(cleaned)
        if (element == null) return CustomImportResult.Failure(error ?: "Invalid JSON.")
        return parseElementAuto(element, cleaned)
    }

    /** Reads one full custom configuration (the configuration editor's Custom config type). */
    fun parseFullConfig(raw: String?): CustomImportResult {
        val cleaned = cleanText(raw ?: "")
        if (cleaned.isEmpty()) return CustomImportResult.Failure("The configuration is empty.")
        val (element, error) = parseElement(cleaned)
        if (element == null) return CustomImportResult.Failure(error ?: "Invalid JSON.")
        if (element.isJsonArray) {
            return CustomImportResult.Failure("Enter one configuration, not a list of configurations.")
        }
        if (!element.isJsonObject) {
            return CustomImportResult.Failure("The JSON must be an object (a full Xray configuration).")
        }
        val json = element.asJsonObject
        if (!json.has("outbounds") && json.has("protocol")) {
            return CustomImportResult.Failure(
                "This is a single outbound, not a full configuration (the \"outbounds\" array is missing)."
            )
        }
        return parseFullObject(json, cleaned)
    }

    /** Reads one outbound object (the configuration editor's Custom outbound type). */
    fun parseOutbound(raw: String?): CustomImportResult {
        val cleaned = cleanText(raw ?: "")
        if (cleaned.isEmpty()) return CustomImportResult.Failure("The outbound is empty.")
        val (element, error) = parseElement(cleaned)
        if (element == null) return CustomImportResult.Failure(error ?: "Invalid JSON.")
        if (element.isJsonArray) {
            return CustomImportResult.Failure("Enter one outbound object, not a list.")
        }
        if (!element.isJsonObject) {
            return CustomImportResult.Failure("The JSON must be an object (one Xray outbound).")
        }
        val json = element.asJsonObject
        if (json.has("outbounds") && !json.has("protocol")) {
            return CustomImportResult.Failure(
                "This is a full configuration, not a single outbound. Add it as a custom config instead."
            )
        }
        return parseOutboundObject(json)
    }

    /**
     * Why an import produced nothing, in plain words suitable for a toast. Never includes keys, UUIDs, passwords
     * or addresses from the input.
     */
    fun diagnose(raw: String?): String {
        val cleaned = cleanText(raw ?: "")
        if (cleaned.isEmpty()) return "the text is empty — copy a share link or a JSON configuration first."
        return when (val result = parseAuto(cleaned)) {
            is CustomImportResult.Success ->
                "The configuration is valid but could not be saved. Storage may be full."

            is CustomImportResult.Failure -> {
                val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
                when {
                    lines.any { SCHEME.containsMatchIn(it) } ->
                        "No new configuration was found in the text (the link may be invalid or already added)."

                    lines.any { it.startsWith("http://", true) || it.startsWith("https://", true) } ->
                        "The subscription link is already added or could not be updated."

                    else -> result.reason
                }
            }
        }
    }

    /** Removes invisible marks and outer whitespace from copied text. */
    fun cleanText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\uFEFF', '\u200B', '\u200C', '\u200D', '\u2060', '\u00AD' -> Unit
                '\u00A0' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Removes `//` and block comments and trailing commas outside JSON strings, preserving newlines so line
     * numbers in error messages stay true.
     */
    fun stripCommentsAndTrailingCommas(input: String): String {
        val noComments = StringBuilder(input.length)
        var i = 0
        var inString = false
        var escaped = false
        while (i < input.length) {
            val c = input[i]
            if (inString) {
                noComments.append(c)
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                i++
            } else {
                when {
                    c == '"' -> {
                        inString = true
                        noComments.append(c)
                        i++
                    }

                    c == '/' && i + 1 < input.length && input[i + 1] == '/' -> {
                        i += 2
                        while (i < input.length && input[i] != '\n') i++
                    }

                    c == '/' && i + 1 < input.length && input[i + 1] == '*' -> {
                        i += 2
                        while (i + 1 < input.length && !(input[i] == '*' && input[i + 1] == '/')) {
                            if (input[i] == '\n') noComments.append('\n')
                            i++
                        }
                        i = if (i + 1 < input.length) i + 2 else input.length
                    }

                    else -> {
                        noComments.append(c)
                        i++
                    }
                }
            }
        }
        val out = StringBuilder(noComments.length)
        inString = false
        escaped = false
        for (j in noComments.indices) {
            val c = noComments[j]
            if (inString) {
                out.append(c)
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else if (c == '"') {
                inString = true
                out.append(c)
            } else if (c == ',') {
                var k = j + 1
                while (k < noComments.length && noComments[k].isWhitespace()) k++
                val next = noComments.getOrNull(k)
                if (next != '}' && next != ']') out.append(c)
            } else {
                out.append(c)
            }
        }
        return out.toString()
    }

    /**
     * The text to store for an edited custom profile: unchanged when it is already clean JSON, otherwise with the
     * BOM, comments and trailing commas removed so the core can read it.
     */
    fun sanitizeForStore(raw: String): String {
        val cleaned = cleanText(raw)
        val sanitized = stripCommentsAndTrailingCommas(cleaned).trim()
        return if (sanitized == cleaned && cleaned == raw) raw else sanitized
    }

    /** Address and port of an outbound, given its JSON object. */
    internal fun endpointOf(outbound: JsonObject?): Pair<String?, String?> {
        if (outbound == null) return null to null
        val settings = outbound.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return outbound.get("address")?.let { primitiveString(it) } to
                outbound.get("port")?.let { primitiveString(it) }
        primitiveString(settings.get("address"))?.let { address ->
            return address to primitiveString(settings.get("port"))
        }
        for (key in listOf("vnext", "servers")) {
            val array = settings.get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            val first = array.firstOrNull { it.isJsonObject }?.asJsonObject ?: continue
            val address = primitiveString(first.get("address"))
            if (address != null) return address to primitiveString(first.get("port"))
        }
        val peers = settings.get("peers")?.takeIf { it.isJsonArray }?.asJsonArray
        val endpoint = peers?.firstOrNull { it.isJsonObject }?.asJsonObject?.let { primitiveString(it.get("endpoint")) }
        if (endpoint != null) {
            val host = endpoint.substringBeforeLast(':')
            val port = endpoint.substringAfterLast(':')
            return host.ifEmpty { null } to port.ifEmpty { null }
        }
        return null to null
    }

    private fun parseElementAuto(element: JsonElement, original: String): CustomImportResult {
        return when {
            element.isJsonArray -> parseFullArray(element.asJsonArray)
            element.isJsonObject -> {
                val json = element.asJsonObject
                when {
                    json.has("outbounds") -> parseFullObject(json, original)
                    json.has("protocol") && json.get("protocol")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } == true ->
                        parseOutboundObject(json)

                    json.has("inbounds") || json.has("routing") || json.has("dns") ->
                        CustomImportResult.Failure("The configuration is missing its \"outbounds\" array.")

                    else -> CustomImportResult.Failure(
                        "Unrecognized JSON: expected a full Xray configuration (with \"outbounds\") or one outbound (with \"protocol\")."
                    )
                }
            }

            else -> CustomImportResult.Failure("The JSON must be an object or an array of configurations.")
        }
    }

    private fun parseFullArray(array: JsonArray): CustomImportResult {
        if (array.size() == 0) return CustomImportResult.Failure("The configuration list is empty.")
        val profiles = mutableListOf<ParsedCustomProfile>()
        array.forEachIndexed { index, element ->
            if (!element.isJsonObject) {
                return CustomImportResult.Failure("Configuration #${index + 1} is not a JSON object.")
            }
            val json = element.asJsonObject
            if (!json.has("outbounds") && json.has("protocol")) {
                return CustomImportResult.Failure(
                    "Configuration #${index + 1} is a single outbound, not a full configuration."
                )
            }
            when (val result = parseFullObject(json, element.toString())) {
                is CustomImportResult.Failure ->
                    return CustomImportResult.Failure("Configuration #${index + 1}: ${result.reason}")

                is CustomImportResult.Success -> profiles += result.profiles
            }
        }
        return CustomImportResult.Success(profiles)
    }

    private fun parseFullObject(json: JsonObject, original: String): CustomImportResult {
        val outboundsElement = json.get("outbounds")
            ?: return CustomImportResult.Failure("The configuration has no \"outbounds\" array.")
        if (outboundsElement.isJsonNull) {
            return CustomImportResult.Failure("The configuration has no \"outbounds\" array.")
        }
        if (!outboundsElement.isJsonArray) {
            return CustomImportResult.Failure("\"outbounds\" must be an array of outbounds.")
        }
        val outbounds = outboundsElement.asJsonArray
        if (outbounds.size() == 0) {
            return CustomImportResult.Failure("The configuration has no outbounds in \"outbounds\".")
        }
        var proxy: JsonObject? = null
        var first: JsonObject? = null
        outbounds.forEachIndexed { index, element ->
            if (!element.isJsonObject) {
                return CustomImportResult.Failure("Outbound #${index + 1} is not a JSON object.")
            }
            val outbound = element.asJsonObject
            val protocol = primitiveString(outbound.get("protocol"))
            if (protocol.isNullOrBlank()) {
                return CustomImportResult.Failure("Outbound #${index + 1} has no \"protocol\".")
            }
            if (protocol.lowercase() !in KNOWN_PROTOCOLS) {
                return CustomImportResult.Failure("Outbound #${index + 1} uses unsupported protocol \"${safeLabel(protocol)}\".")
            }
            if (first == null) first = outbound
            if (proxy == null && protocol.lowercase() in PROXY_PROTOCOLS) proxy = outbound
        }
        val target = proxy ?: first
        val (address, port) = endpointOf(target)
        val remarks = primitiveString(json.get("remarks"))?.takeIf { it.isNotBlank() }
            ?: defaultRemarks(address, port)
        val raw = JsonUtil.toJsonPretty(json) ?: original
        val profile = ProfileItem.create(EConfigType.CUSTOM).apply {
            this.remarks = remarks
            server = address
            serverPort = port
        }
        return CustomImportResult.Success(listOf(ParsedCustomProfile(profile, raw)))
    }

    private fun parseOutboundObject(json: JsonObject): CustomImportResult {
        val protocol = primitiveString(json.get("protocol"))
        if (protocol.isNullOrBlank()) {
            return CustomImportResult.Failure("The outbound JSON needs a \"protocol\" field.")
        }
        if (protocol.lowercase() !in KNOWN_PROTOCOLS) {
            return CustomImportResult.Failure("Unsupported outbound protocol \"${safeLabel(protocol)}\".")
        }
        val (address, port) = endpointOf(json)
        val remarks = primitiveString(json.get("tag"))?.takeIf { it.isNotBlank() } ?: "Custom outbound"
        val tagged = JsonObject().apply {
            addProperty("tag", AppConfig.TAG_PROXY)
            for ((key, value) in json.entrySet()) {
                if (key != "tag") add(key, value)
            }
        }
        val raw = JsonUtil.toJsonPretty(tagged) ?: tagged.toString()
        val profile = ProfileItem.create(EConfigType.CUSTOM_OUTBOUND).apply {
            this.remarks = remarks
            server = address
            serverPort = port
        }
        return CustomImportResult.Success(listOf(ParsedCustomProfile(profile, raw)))
    }

    private fun parseElement(cleaned: String): Pair<JsonElement?, String?> {
        val sanitized = stripCommentsAndTrailingCommas(cleaned).trim()
        if (sanitized.isEmpty()) return null to "The JSON is empty."
        return try {
            val element = JsonParser.parseString(sanitized)
            if (element == null || element.isJsonNull) {
                null to "The JSON is empty."
            } else {
                element to null
            }
        } catch (e: Exception) {
            null to jsonErrorReason(e)
        }
    }

    private fun jsonErrorReason(error: Throwable): String {
        val messages = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .map { it.substringAfter("Exception: ", it) }
            .filter { it.isNotBlank() }
            .toList()
        val detailed = messages.firstOrNull { LINE_COLUMN.containsMatchIn(it) || it.contains("Unterminated") }
            ?: messages.firstOrNull()
            ?: "malformed JSON"
        val location = LINE_COLUMN.find(detailed)?.let {
            " at line ${it.groupValues[1]}, column ${it.groupValues[2]}"
        }
        val brief = detailed.substringBefore(" at line").substringBefore(" path ")
            .replace(Regex("""\s+"""), " ")
            .take(120)
            .ifBlank { "malformed JSON" }
        return "Invalid JSON$location: $brief."
    }

    private fun describeNonJson(cleaned: String): String {
        val scheme = SCHEME.find(cleaned)?.groupValues?.get(1)
        return if (scheme != null) {
            "Unsupported link scheme \"${scheme}://\". Supported links: vless://, vmess://, trojan://, " +
                "ss://, socks://, http://, wireguard://, hysteria2://, aether://."
        } else {
            "Not a valid share link or JSON configuration."
        }
    }

    private fun defaultRemarks(address: String?, port: String?): String =
        if (address.isNullOrBlank()) {
            "Custom config"
        } else if (port.isNullOrBlank()) {
            "Custom · $address"
        } else {
            "Custom · $address:$port"
        }

    private fun safeLabel(value: String): String =
        value.replace(Regex("""[^\w.\-+]"""), "").take(32)

    private fun primitiveString(element: JsonElement?): String? {
        if (element == null || !element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isString || primitive.isNumber || primitive.isBoolean) primitive.asString else null
    }
}
