package com.v2ray.ang.dto.entities

/**
 * SaeidPG: the exact values of the five profile fields the reversible Cloudflare dialMode preset replaces —
 * server (Address), dialMode, finalMask, echConfigList and fingerPrint — captured once, when the preset is first
 * turned on, so that turning it off (or switching between Mode 1 and Mode 2) restores them byte-for-byte.
 *
 * Stored inside the profile's JSON in MMKV, therefore part of the encrypted backup automatically. Null stands for a
 * field that was absent (null) before the preset was turned on; an empty string stays an empty string, so restoring
 * puts back a null as null and "" as "".
 */
data class CfDialModeSnapshot(
    var server: String? = null,
    var dialMode: String? = null,
    var finalMask: String? = null,
    var echConfigList: String? = null,
    var fingerPrint: String? = null,
)
