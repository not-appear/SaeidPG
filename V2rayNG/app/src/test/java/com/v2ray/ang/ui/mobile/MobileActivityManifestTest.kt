package com.v2ray.ang.ui.mobile

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg15: structural guard for the FinalMask Finder crash — every concrete screen (`*Activity`) inside
 * `com.v2ray.ang.ui.mobile` must be declared in `AndroidManifest.xml`, or launching it throws
 * `ActivityNotFoundException` and closes the app (the exact bug Saeid hit on FinalMask Finder). Abstract base classes
 * are skipped: they are never launched themselves.
 */
class MobileActivityManifestTest {

    private fun mainFile(relativeUnderSrcMain: String): File {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    private fun mainDir(relativeUnderSrcMain: String): File {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("missing source dir $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    /** Concrete `*Activity` classes under `ui/mobile`, as their fully qualified names. */
    private fun mobileActivities(): List<String> {
        val root = mainDir("java/com/v2ray/ang/ui/mobile")
        val base = root.walkTopDown().filter { it.isFile && it.name.endsWith("Activity.kt") }.toList()
        val out = mutableListOf<String>()
        for (file in base) {
            val text = file.readText()
            val match = Regex("""^(?!\s*abstract\s)(?:open\s+)?class\s+(\w*Activity)\b""", RegexOption.MULTILINE)
                .find(text) ?: continue
            // Only classes that really extend an Activity (the base classes in ui.mobile.base are abstract).
            val isActivity = Regex("""class\s+${match.groupValues[1]}\b[^{]*:\s*[^{]*Activity""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(text)
            if (!isActivity) continue
            val relative = file.relativeTo(mainDir("java")).path
                .removeSuffix(".kt")
                .replace(File.separatorChar, '.')
            out += relative
        }
        return out.sorted()
    }

    /** Every activity name `AndroidManifest.xml` declares, normalized to a full class name. */
    private fun declaredActivities(): Set<String> {
        val manifest = mainFile("AndroidManifest.xml").readText()
        return Regex("""android:name="([^"]*Activity)"""").findAll(manifest).map { match ->
            val name = match.groupValues[1]
            if (name.startsWith(".")) "com.v2ray.ang$name" else name
        }.toSet()
    }

    @Test
    fun everyConcreteMobileActivityIsDeclaredInTheManifest() {
        val declared = declaredActivities()
        val activities = mobileActivities()
        assertTrue(activities.contains("com.v2ray.ang.ui.mobile.FinalMaskFinderActivity"), "the scan must see the FinalMask Finder screen")
        assertTrue(activities.contains("com.v2ray.ang.ui.mobile.DiagnosticsActivity"))
        assertTrue(activities.contains("com.v2ray.ang.ui.mobile.OfflineGuideActivity"))
        val missing = activities.filterNot { it in declared }
        assertTrue(missing.isEmpty(), "ui.mobile activities missing from AndroidManifest.xml: $missing")
    }

    @Test
    fun finalMaskFinderAndOfflineGuideAreDeclaredUnexported() {
        val manifest = mainFile("AndroidManifest.xml").readText()
        listOf("FinalMaskFinderActivity", "OfflineGuideActivity").forEach { name ->
            val entry = Regex("""<activity\s+android:name="\.ui\.mobile\.$name"([^>]*)/?>""", RegexOption.DOT_MATCHES_ALL)
                .find(manifest)
            assertNotNull(entry, "$name must be declared in AndroidManifest.xml")
            assertTrue(entry!!.groupValues[1].contains("android:exported=\"false\""), "$name must be unexported")
        }
    }
}
