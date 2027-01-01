package com.v2ray.ang.handler

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg17: «Save / Share Offline HTML» — exports the active Rescue Tools page as ONE self-contained
 * `.html` file (`SaeidPG-Rescue-Offline.html`) that can be sent to a family phone or a PC over Bluetooth / USB /
 * SHAREit with zero internet, and opens in any browser with working copy buttons and the live data.
 *
 * The file is built from the bundled `quick-tips.html` template with its baseline JSON replaced by the decrypted
 * survival bundle's `rescueData` when one is present (falling back to the page's built-in baseline), plus an
 * `exportInfo` marker so the page renders as an offline export. Only public rescue data goes in: the passphrase,
 * the custom mirror URL and any key are never passed to this builder — [SurvivalBundleCodec.toRescueJson] strips
 * `guideHtml` too.
 *
 * Sharing uses the standard `ACTION_SEND` chooser with the app's existing [FileProvider] (`${packageName}.cache`,
 * the same one the log/backup sharing already uses) — zero extra permissions, zero network calls. Pure parts are
 * unit-tested in RescueExportTest.
 */
object RescueExport {

    /** The one file name a family member sees on the other phone. */
    const val FILE_NAME = "SaeidPG-Rescue-Offline.html"

    /** Sub-folder of the app cache the export is written to (served by the existing FileProvider). */
    const val CACHE_SUBDIR = "export"

    const val MIME_TYPE = "text/html"

    /** The label the exported page shows as its source in the freshness badge. */
    const val EXPORT_LABEL = "خروجی آفلاین SaeidPG"

    private const val BASELINE_OPEN = "<script id=\"baseline\" type=\"application/json\">"
    private const val SCRIPT_CLOSE = "</script>"
    private const val INFO_KEY = "exportInfo"

    /** `yyyy-MM-dd HH:mm` in the phone's timezone, the moment the file was made. */
    fun exportedOn(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(nowMs))

    /** The built-in baseline JSON of the bundled Rescue Tools page, or null when [template] is not that page. */
    fun baselineJson(template: String): String? {
        val start = template.indexOf(BASELINE_OPEN)
        if (start < 0) return null
        val from = start + BASELINE_OPEN.length
        val end = template.indexOf(SCRIPT_CLOSE, from)
        if (end < 0) return null
        return template.substring(from, end).trim()
    }

    /**
     * JSON made safe to sit inside a `<script>` block: `</` cannot close the tag (written as `<\/`, the same value
     * in JSON) and the JavaScript line separators stay escaped.
     */
    fun scriptSafe(json: String): String = json
        .replace("</", "<\\/")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

    /**
     * Builds the single self-contained export HTML: the bundled Rescue Tools page with its baseline JSON replaced by
     * [liveJson] (the decrypted bundle's rescue data — metadata + `rescueData` only) when present, or the page's own
     * built-in baseline otherwise, and an `exportInfo` marker (label + [exportedOn]) added so the page renders as an
     * offline export instead of a live in-app page. Without a readable baseline the template is returned unchanged.
     */
    fun buildHtml(template: String, liveJson: String?, exportedOn: String): String {
        val start = template.indexOf(BASELINE_OPEN)
        if (start < 0) return template
        val from = start + BASELINE_OPEN.length
        val end = template.indexOf(SCRIPT_CLOSE, from)
        if (end < 0) return template
        val sourceJson = liveJson?.takeIf { it.isNotBlank() } ?: template.substring(from, end).trim()
        val obj = runCatching { JsonParser.parseString(sourceJson) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return template
        val info = JsonObject().apply {
            addProperty("label", EXPORT_LABEL)
            addProperty("exportedOn", exportedOn)
        }
        obj.add(INFO_KEY, info)
        val json = scriptSafe(obj.toString())
        return template.substring(0, from) + "\n" + json + "\n" + template.substring(end)
    }

    /** True when [html] carries any of the [secrets] (passphrase, custom mirror URL) — must always stay false. */
    fun containsAnySecret(html: String, secrets: List<String?>): Boolean =
        secrets.filterNotNull().map { it.trim() }.filter { it.length >= 4 }.any { html.contains(it) }

    /** Writes the export to `cacheDir/export/SaeidPG-Rescue-Offline.html` (the FileProvider root) and returns it. */
    fun writeToCache(context: Context, html: String): File {
        val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        dir.listFiles()?.forEach { stale ->
            if (stale.isFile && stale.name != FILE_NAME) stale.delete()
        }
        val file = File(dir, FILE_NAME)
        file.writeText(html, Charsets.UTF_8)
        return file
    }

    /**
     * The standard share sheet for [file]: `ACTION_SEND` with `text/html`, the FileProvider content URI as the
     * stream, a matching [ClipData] and the read grant so Bluetooth / SHAREit / any browser receive the file —
     * nothing else and no permission.
     */
    fun shareIntent(context: Context, file: File, chooserTitle: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.cache", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, FILE_NAME)
            clipData = ClipData.newUri(context.contentResolver, FILE_NAME, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
