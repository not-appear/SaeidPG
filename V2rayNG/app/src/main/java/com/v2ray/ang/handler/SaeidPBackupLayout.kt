package com.v2ray.ang.handler

import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg11: the layout of a SaeidP (Windows) backup archive, `SaeidP_Backup_*.zip`.
 *
 * SaeidP's backup (`BackupArchive.CreateAsync` in `not-appear/SaeidP`) zips the Windows config folder
 * `guiConfigs` as `guiConfigs/<relative path>`, with `guiNDB.db` (SQLite), `guiNConfig.json` and the
 * optional sub-folders `aether/` (WARP keys) and `custom/` inside. Older tools can wrap the folder in a
 * parent directory (`<dir>/guiConfigs/...`); the prefix before `guiConfigs/` is kept as-is and every
 * entry is resolved relative to it.
 *
 * Every entry name is validated before anything is extracted: absolute paths, drive letters, NUL bytes
 * and `..`/`.` segments make the whole archive unsafe and reject it (zip-slip protection), and two
 * entries writing the same destination are rejected as well. This object is pure JVM so unit tests can
 * cover the detection on synthetic archives.
 */
object SaeidPBackupLayout {

    const val CONFIG_DIR = "guiConfigs"
    const val DATABASE_FILE = "guiNDB.db"
    const val CONFIG_FILE = "guiNConfig.json"

    sealed interface Inspection {
        /** Every file of the config folder mapped: [prefix] is up to and including `guiConfigs/`, [files] relative to it. */
        data class Valid(val prefix: String, val files: List<String>) : Inspection

        /** An entry could escape the config folder; the archive is rejected whole. */
        data class UnsafeEntry(val entry: String) : Inspection

        /** No `guiConfigs/guiNDB.db` inside: not a SaeidP backup. */
        data object MissingDatabase : Inspection
    }

    internal class Entry(val raw: String, val name: String, val directory: Boolean)

    /** Inspects the raw entry names of an archive (as `ZipFile`/`ZipInputStream` give them). */
    fun inspect(entryNames: List<String>): Inspection {
        val entries = ArrayList<Entry>(entryNames.size)
        for (raw in entryNames) {
            val name = normalize(raw) ?: return Inspection.UnsafeEntry(raw)
            entries += Entry(raw, name, raw.endsWith('/') || raw.endsWith('\\'))
        }

        var prefix: String? = null
        for (entry in entries) {
            if (entry.directory) continue
            val p = configPrefix(entry.name) ?: continue
            val relative = entry.name.substring(p.length)
            if (relative.equals(DATABASE_FILE, ignoreCase = true)) {
                prefix = p
                break
            }
        }
        if (prefix == null) return Inspection.MissingDatabase

        val files = ArrayList<String>()
        val destinations = HashSet<String>()
        for (entry in entries) {
            if (entry.directory) continue
            val p = configPrefix(entry.name) ?: continue
            if (!p.equals(prefix, ignoreCase = true)) continue
            val relative = entry.name.substring(p.length)
            if (relative.isEmpty()) continue
            if (!destinations.add(relative.lowercase(Locale.ROOT))) return Inspection.UnsafeEntry(entry.raw)
            files += relative
        }
        return Inspection.Valid(prefix, files)
    }

    /**
     * The entry name with `\` turned into `/`, or null when it is unsafe to extract: empty, absolute,
     * a drive path (`C:...`), with a NUL byte, or carrying a `..` or `.` segment.
     */
    fun normalize(raw: String): String? {
        if (raw.isEmpty()) return null
        val name = raw.replace('\\', '/')
        if (name.startsWith("/")) return null
        if (name.length >= 2 && name[1] == ':' && name[0].isLetter()) return null
        if (name.indexOf('\u0000') >= 0) return null
        val parts = name.trimEnd('/').split('/')
        if (parts.any { it == ".." || it == "." }) return null
        val cleaned = parts.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return null
        return cleaned.joinToString("/")
    }

    /**
     * The prefix up to and including the last `guiConfigs/` segment of [normalized], or null when it
     * has none. The last segment wins, as SaeidP's own `BackupArchive.Extract` cuts a wrapped archive there.
     */
    internal fun configPrefix(normalized: String): String? {
        val lower = normalized.lowercase(Locale.ROOT)
        val marker = "$CONFIG_DIR/".lowercase(Locale.ROOT)
        val idx = lower.lastIndexOf(marker)
        if (idx < 0) return null
        if (idx > 0 && lower[idx - 1] != '/') return null
        return normalized.substring(0, idx + marker.length)
    }

    /** Whether [relative] stays inside a folder once joined to it: no absolute path, no `..`. */
    fun isSafeRelative(relative: String): Boolean {
        val normalized = normalize(relative) ?: return false
        return normalized == relative.replace('\\', '/').trimEnd('/')
    }

    /** A destination file name only (no folder, no `..`). */
    fun isPlainFileName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\') &&
            !name.contains(':') && !name.contains('\u0000')
}
