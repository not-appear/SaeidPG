package com.v2ray.ang.fmt

import com.google.gson.JsonParser
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType

object CustomFmt : FmtBase() {
    /**
     * Parses a JSON string into a ProfileItem object.
     *
     * @param str the JSON string to parse
     * @return the parsed ProfileItem object
     * @throws com.google.gson.JsonParseException when [str] is not valid JSON
     */
    fun parse(str: String): ProfileItem {
        val config = ProfileItem.create(EConfigType.CUSTOM)

        // SaeidPG: read the JSON directly instead of through V2rayConfig's model, whose non-null
        // outbounds list throws when a configuration has none; an empty or outbound-less config
        // still yields a profile here (the importer and the editor validate before storing one).
        val json = JsonParser.parseString(str).asJsonObject
        val outbounds = json.get("outbounds")?.takeIf { it.isJsonArray }?.asJsonArray
        val outbound = outbounds
            ?.filter { it.isJsonObject }
            ?.map { it.asJsonObject }
            ?.firstOrNull { outbound ->
                val protocol = outbound.get("protocol")?.takeIf { it.isJsonPrimitive }?.asString
                protocol != null && EConfigType.entries.any { it.name.equals(protocol, true) }
            }

        val remarks = json.get("remarks")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        config.remarks = remarks?.takeIf { it.isNotBlank() } ?: System.currentTimeMillis().toString()
        val (address, port) = CustomConfigImport.endpointOf(outbound)
        config.server = address
        config.serverPort = port

        return config
    }
}
