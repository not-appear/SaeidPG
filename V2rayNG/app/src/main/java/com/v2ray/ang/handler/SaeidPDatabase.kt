package com.v2ray.ang.handler

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.Closeable
import java.io.File
import java.io.IOException

/** A read-only view of a SaeidP database: the rows of one table, empty when the table is absent. */
interface SaeidPDatabase : Closeable {
    fun rows(table: String): List<SaeidPRow>
}

/**
 * SaeidPG 2.4.9-Spg11: reads a copied `guiNDB.db` directly with Android's built-in SQLite, read-only
 * (`OPEN_READONLY`), so the original database inside the zip is never touched. Each row is returned
 * as a [SaeidPRow] keyed by its column names; a table an older backup lacks reads as empty. The
 * temporary file is deleted by the caller after parsing (see [AndroidSaeidPBackupReader]).
 */
class AndroidSaeidPDatabase private constructor(private val db: SQLiteDatabase) : SaeidPDatabase {

    override fun rows(table: String): List<SaeidPRow> {
        if (table.isEmpty() || !table.all { it.isLetterOrDigit() || it == '_' }) return emptyList()
        try {
            val exists = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
                arrayOf(table)
            ).use { it.moveToFirst() }
            if (!exists) return emptyList()
            val rows = ArrayList<SaeidPRow>()
            db.rawQuery("SELECT * FROM \"$table\"", null).use { cursor ->
                val columns = cursor.columnNames
                while (cursor.moveToNext()) {
                    val values = HashMap<String, Any?>(columns.size * 2)
                    for (index in columns.indices) {
                        values[columns[index]] = when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index)
                            else -> null
                        }
                    }
                    rows.add(SaeidPRow(values))
                }
            }
            return rows
        } catch (e: SQLiteException) {
            throw SaeidPImportException(SaeidPImportError.DATABASE_UNREADABLE, e.message)
        }
    }

    override fun close() {
        db.close()
    }

    companion object {
        /** Opens [file] read-only; throws [SaeidPImportException] when it is not a readable SQLite database. */
        fun open(file: File): AndroidSaeidPDatabase {
            val database = try {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            } catch (e: Exception) {
                throw SaeidPImportException(SaeidPImportError.DATABASE_UNREADABLE, e.message)
            }
            try {
                database.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            } catch (e: Exception) {
                database.close()
                throw SaeidPImportException(SaeidPImportError.DATABASE_UNREADABLE, e.message)
            }
            return AndroidSaeidPDatabase(database)
        }
    }
}

/** The tables, config JSON and files of one opened SaeidP zip, as [SaeidPBackupParser] reads them. */
private class ZipSaeidPBackupSource(
    private val zip: SaeidPZipBackup,
    private val database: SaeidPDatabase,
) : SaeidPBackupSource {

    override fun rows(table: String): List<SaeidPRow> = database.rows(table)

    override fun configJson(): String? =
        zip.read(SaeidPBackupLayout.CONFIG_FILE)?.toString(Charsets.UTF_8)

    override fun file(relativePath: String): ByteArray? = zip.read(relativePath)

    override fun filesIn(folder: String): List<String> = zip.filesIn(folder)
}

/**
 * SaeidPG 2.4.9-Spg11: the Android side of reading a SaeidP backup: validates the zip layout, copies
 * only `guiNDB.db` to [workDir] for the read-only SQLite connection and hands the parser a source
 * that reads the config JSON and the files straight from the archive in memory. Nothing is written
 * to MMKV here.
 */
object AndroidSaeidPBackupReader {

    private const val MAX_DATABASE_BYTES = 256L * 1024 * 1024

    fun read(zipFile: File, workDir: File): SaeidPBackupData {
        SaeidPZipBackup(zipFile).use { zip ->
            val dbBytes = zip.read(SaeidPBackupLayout.DATABASE_FILE, MAX_DATABASE_BYTES)
                ?: throw SaeidPImportException(SaeidPImportError.DATABASE_UNREADABLE)
            val dbFile = File(workDir, SaeidPBackupLayout.DATABASE_FILE)
            try {
                dbFile.writeBytes(dbBytes)
            } catch (e: IOException) {
                throw SaeidPImportException(SaeidPImportError.READ_FAILED, e.message)
            }
            try {
                AndroidSaeidPDatabase.open(dbFile).use { database ->
                    return SaeidPBackupParser.parse(ZipSaeidPBackupSource(zip, database))
                }
            } finally {
                dbFile.delete()
            }
        }
    }
}
