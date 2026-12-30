package com.v2ray.ang.handler

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * SaeidPG 2.4.9-Spg11: a SaeidP backup archive opened for reading. The entry names are validated by
 * [SaeidPBackupLayout] first (an unsafe or duplicate destination rejects the whole archive); files
 * are then looked up by their path relative to `guiConfigs/`, case-insensitively, and read into
 * memory only when asked for, so nothing of the archive is ever extracted blindly.
 *
 * Pure JVM (java.util.zip), so unit tests build real zip files and exercise it.
 */
class SaeidPZipBackup(file: File) : Closeable {

    private val zip: ZipFile
    private val prefix: String
    private val entries: Map<String, ZipEntry>

    /** The relative paths of the config folder's files (original case), e.g. `guiNDB.db`, `aether/aether.toml`. */
    val files: List<String>

    init {
        zip = try {
            ZipFile(file)
        } catch (e: IOException) {
            throw SaeidPImportException(SaeidPImportError.NOT_A_SAEIDP_BACKUP, e.message)
        } catch (e: ZipException) {
            throw SaeidPImportException(SaeidPImportError.NOT_A_SAEIDP_BACKUP, e.message)
        }
        try {
            val names = ArrayList<String>()
            zip.entries().asSequence().forEach { names += it.name }
            val inspection = SaeidPBackupLayout.inspect(names)
            when (inspection) {
                is SaeidPBackupLayout.Inspection.UnsafeEntry ->
                    throw SaeidPImportException(SaeidPImportError.UNSAFE_ENTRY, inspection.entry)

                SaeidPBackupLayout.Inspection.MissingDatabase ->
                    throw SaeidPImportException(SaeidPImportError.NOT_A_SAEIDP_BACKUP)

                is SaeidPBackupLayout.Inspection.Valid -> {
                    prefix = inspection.prefix
                    files = inspection.files
                }
            }
            val map = HashMap<String, ZipEntry>()
            val iterator = zip.entries()
            while (iterator.hasMoreElements()) {
                val entry = iterator.nextElement()
                if (entry.isDirectory) continue
                val normalized = SaeidPBackupLayout.normalize(entry.name) ?: continue
                val entryPrefix = SaeidPBackupLayout.configPrefix(normalized) ?: continue
                if (!entryPrefix.equals(prefix, ignoreCase = true)) continue
                val relative = normalized.substring(entryPrefix.length)
                map[relative.lowercase(Locale.ROOT)] = entry
            }
            entries = map
        } catch (e: Throwable) {
            zip.close()
            throw e
        }
    }

    /** The files directly inside [folder] (e.g. `aether`), as paths relative to `guiConfigs/`. */
    fun filesIn(folder: String): List<String> {
        val normalized = folder.trim('/').lowercase(Locale.ROOT)
        return files.filter { relative ->
            val lower = relative.lowercase(Locale.ROOT)
            if (normalized.isEmpty()) {
                !lower.contains('/')
            } else {
                lower.startsWith("$normalized/") &&
                    lower.substring(normalized.length + 1).let { rest -> rest.isNotEmpty() && !rest.contains('/') }
            }
        }.sorted()
    }

    /** The bytes of [relativePath] (relative to `guiConfigs/`), or null when absent, too large or unreadable. */
    fun read(relativePath: String, maxBytes: Long = DEFAULT_MAX_READ_BYTES): ByteArray? {
        val key = relativePath.trim('/').lowercase(Locale.ROOT)
        val entry = entries[key] ?: return null
        if (entry.size > maxBytes) return null
        return try {
            zip.getInputStream(entry).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (e: IOException) {
            null
        }
    }

    override fun close() {
        zip.close()
    }

    companion object {
        const val DEFAULT_MAX_READ_BYTES = 256L * 1024 * 1024
    }
}
