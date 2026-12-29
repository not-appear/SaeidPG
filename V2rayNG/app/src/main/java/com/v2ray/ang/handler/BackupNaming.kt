package com.v2ray.ang.handler

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * SaeidPG 2.4.9-Spg6: the backup file name format.
 *
 * A backup is named **`SaeidPG_Backup_YYYY-MM-DD_HH-mm.zip`** — the local date joined with `_` and the local
 * time joined with `-`, because `/` is not a legal character in a file name on Android or Windows. The same
 * name is used for the plain zip and for the `SNGENC01`-encrypted file (the encryption is marked by the
 * file's magic header, not its extension), so share, local export and restore all agree.
 *
 * Restore never looks at the name — a backup is recognised by its content (`ZipUtil.restoreToFolder` and the
 * `SNGENC01` magic of [com.v2ray.ang.util.BackupCrypto.isEncrypted]) — so old backups named
 * `<app>_yyyy-MM-dd-HH-mm-ss.zip` (and SaeidNG's own names) still restore exactly as before.
 * [isBackupFileName] only reports which names follow SaeidPG's format (new or legacy), for display/filtering.
 *
 * Pure JVM (no Android imports), unit-tested in BackupFileNameTest.
 */
object BackupNaming {

    const val DEFAULT_PREFIX = "SaeidPG"
    const val STAMP_PATTERN = "yyyy-MM-dd_HH-mm"
    const val LEGACY_STAMP_PATTERN = "yyyy-MM-dd-HH-mm-ss"
    const val EXTENSION = ".zip"
    const val BACKUP_MARKER = "_Backup_"

    private val NEW_NAME = Regex("""^.+_Backup_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}\.zip$""")
    private val LEGACY_NAME = Regex("""^.+_\d{4}-\d{2}-\d{2}-\d{2}-\d{2}-\d{2}\.zip$""")

    /**
     * The prefix put before `_Backup_`: the app name trimmed, with whitespace turned into `_` and the
     * characters a file system refuses (`/ \ : * ? " < > |`) turned into `-`. Falls back to [DEFAULT_PREFIX]
     * when nothing usable is left.
     */
    fun prefixOf(appName: String?): String {
        val cleaned = appName.orEmpty().trim()
            .map { ch ->
                when {
                    ch.isWhitespace() -> '_'
                    ch in "/\\:*?\"<>|" -> '-'
                    ch.isISOControl() -> '-'
                    else -> ch
                }
            }
            .joinToString("")
            .trim('_', '-', '.')
        return cleaned.ifEmpty { DEFAULT_PREFIX }
    }

    /** The local `yyyy-MM-dd_HH-mm` stamp of [millis] (letters and digits are locale-neutral). */
    fun timestamp(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val format = SimpleDateFormat(STAMP_PATTERN, Locale.US)
        format.timeZone = timeZone
        return format.format(Date(millis))
    }

    /** The full backup file name for [millis]: `<prefix>_Backup_YYYY-MM-DD_HH-mm.zip`. */
    fun fileName(
        appName: String?,
        millis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String = "${prefixOf(appName)}$BACKUP_MARKER${timestamp(millis, timeZone)}$EXTENSION"

    /** The legacy `<app>_yyyy-MM-dd-HH-mm-ss.zip` name this version used before 2.4.9-Spg6. */
    fun legacyFileName(
        appName: String?,
        millis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val format = SimpleDateFormat(LEGACY_STAMP_PATTERN, Locale.US)
        format.timeZone = timeZone
        return "${prefixOf(appName)}_${format.format(Date(millis))}$EXTENSION"
    }

    /** Whether [name] follows SaeidPG's backup name format, current (`_Backup_`) or legacy. */
    fun isBackupFileName(name: String?): Boolean {
        val base = name?.trim()?.substringAfterLast('/')?.substringAfterLast('\\') ?: return false
        return NEW_NAME.matches(base) || LEGACY_NAME.matches(base)
    }
}
