package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/** SaeidPG 2.4.9-Spg6: backup export file names — SaeidPG_Backup_YYYY-MM-DD_HH-mm.zip. */
class BackupFileNameTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun millisUtc(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
        GregorianCalendar(utc).apply {
            clear()
            set(year, month, day, hour, minute, second)
        }.timeInMillis

    @Test
    fun theExportNameFollowsTheNewFormat() {
        val millis = millisUtc(2026, Calendar.DECEMBER, 29, 8, 15, 5)
        assertEquals("SaeidPG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("SaeidPG", millis, utc))
        // Minutes only — the seconds of the export do not enter the stamp.
        assertEquals("SaeidPG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("SaeidPG", millisUtc(2026, Calendar.DECEMBER, 29, 8, 15, 59), utc))
        assertEquals("SaeidPG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("SaeidPG", millis, utc))
    }

    @Test
    fun theStampUsesDashInsideTheDateAndUnderscoreBeforeTheTime() {
        val millis = millisUtc(2026, Calendar.JANUARY, 5, 23, 7, 0)
        val name = BackupNaming.fileName("SaeidPG", millis, utc)
        assertEquals("SaeidPG_Backup_2026-01-05_23-07.zip", name)
        assertTrue(name.endsWith(".zip"))
        assertFalse(name.contains('/'), "a file name must never contain a slash")
        assertFalse(name.contains(':'), "a file name must never contain a colon")
        assertEquals(Regex("""^SaeidPG_Backup_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}\.zip$""").matches(name), true)
    }

    @Test
    fun thePrefixComesFromTheAppNameAndIsSanitized() {
        val millis = millisUtc(2026, Calendar.DECEMBER, 29, 8, 15, 0)
        assertEquals("SaeidPG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName(null, millis, utc))
        assertEquals("SaeidPG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("   ", millis, utc))
        assertEquals("My_App_Backup_2026-12-29_08-15.zip", BackupNaming.fileName(" My App ", millis, utc))
        assertEquals("Saeid-PG_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("Saeid/PG", millis, utc))
        assertEquals("a-b_Backup_2026-12-29_08-15.zip", BackupNaming.fileName("a:b", millis, utc))
        assertEquals("SaeidPG", BackupNaming.prefixOf(null))
        assertEquals("SaeidPG", BackupNaming.prefixOf("///"))
    }

    @Test
    fun legacyNamesAreStillRecognizedForRestoreCompatibility() {
        val millis = millisUtc(2026, Calendar.DECEMBER, 28, 22, 5, 9)
        val legacy = BackupNaming.legacyFileName("SaeidPG", millis, utc)
        assertEquals("SaeidPG_2026-12-28-22-05-09.zip", legacy)
        assertTrue(BackupNaming.isBackupFileName(legacy))
        assertTrue(BackupNaming.isBackupFileName(BackupNaming.fileName("SaeidPG", millis, utc)))
        // Names from other apps (e.g. SaeidNG) share the legacy shape and are recognised as legacy names;
        // restore itself is content-based, so their backups still restore.
        assertTrue(BackupNaming.isBackupFileName("SaeidNG_2026-12-27-19-10-00.zip"))
        assertFalse(BackupNaming.isBackupFileName("random.zip"))
        assertFalse(BackupNaming.isBackupFileName(null))
        assertFalse(BackupNaming.isBackupFileName("SaeidPG_Backup_2026-12-29_08-15.txt"))
    }

    @Test
    fun theSameNameIsUsedForPlainAndEncryptedArchives() {
        // BackupCrypto marks encryption with the SNGENC01 magic header inside the .zip, so the name has no
        // encrypted-vs-plain suffix to keep in sync.
        val millis = millisUtc(2026, Calendar.DECEMBER, 29, 8, 15, 0)
        val name = BackupNaming.fileName("SaeidPG", millis, utc)
        assertTrue(name.endsWith(BackupNaming.EXTENSION))
        assertEquals(1, name.count { it == '.' })
        assertTrue(BackupNaming.fileName("SaeidPG", millis, utc) == name)
    }
}
