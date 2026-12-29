package com.v2ray.ang.handler

/**
 * SaeidPG 2.4.9-Spg7: the shared launch contract of the clean-IP scanner screen.
 *
 * The Spg6 build crashed on tap because `CleanIpScannerActivity` was never declared in
 * `AndroidManifest.xml`, so every launch path (drawer, overflow menu, "Scan clean IP" under the
 * Cloudflare dialMode fields) threw `ActivityNotFoundException`. The activity is now declared at
 * [ACTIVITY_CLASS_NAME], and every entry point uses these extras through [normalizeRequest] so a
 * blank or missing target can never reach the screen as an invalid extra. Pure JVM, covered by
 * CleanIpScannerLaunchTest (which also parses the manifest and checks every launch path).
 */
object CleanIpScannerContract {

    const val ACTIVITY_CLASS_NAME = "com.v2ray.ang.ui.mobile.CleanIpScannerActivity"

    const val EXTRA_PICK_MODE = "clean_ip_pick_mode"
    const val EXTRA_TARGET_GUID = "clean_ip_target_guid"
    const val EXTRA_SUBSCRIPTION_ID = "clean_ip_subscription_id"
    const val EXTRA_PICKED_IP = "clean_ip_picked_ip"

    /** Normalized launch extras: blank strings become null, so the screen sees a clean request. */
    data class Request(
        val pickMode: Boolean = false,
        val targetGuid: String? = null,
        val targetSubId: String? = null,
    )

    fun normalizeRequest(pickMode: Boolean, targetGuid: String? = null, targetSubId: String? = null): Request =
        Request(
            pickMode = pickMode,
            targetGuid = targetGuid?.trim()?.takeIf { it.isNotEmpty() },
            targetSubId = targetSubId?.trim()?.takeIf { it.isNotEmpty() },
        )

    /** A picked result is accepted only when it is a valid IPv4/IPv6 literal; null otherwise. */
    fun normalizePickedIp(raw: String?): String? = CleanIpApply.target(raw)?.ip

    /** Whether the result code plus extras form a valid picker result. */
    fun isValidPickResult(resultOk: Boolean, pickedIp: String?): Boolean =
        resultOk && normalizePickedIp(pickedIp) != null
}
