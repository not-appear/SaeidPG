package com.v2ray.ang.ui.mobile

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg17: the bottom navigation bar overlap fix. Every mobile screen that draws edge-to-edge
 * (`contentWindowInsets = WindowInsets(0)`) must inset its own viewport with `navigationBarsPadding()`, otherwise its
 * rows slide under Android's 3-button or gesture navigation bar — the bug Saeid saw on Rescue Tools, the full guide,
 * the encrypted survival bundle settings and the subscriptions list.
 */
class EdgeToEdgeInsetsTest {

    private fun mobileSources(): List<File> {
        val roots = listOf(
            File("src/main/java/com/v2ray/ang/ui/mobile"),
            File("app/src/main/java/com/v2ray/ang/ui/mobile"),
            File("V2rayNG/app/src/main/java/com/v2ray/ang/ui/mobile"),
        )
        val root = roots.firstOrNull { it.isDirectory }
            ?: error("missing ui/mobile sources: ${roots.map { it.absolutePath }}")
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    private fun src(suffix: String): String {
        val f = mobileSources().first { it.path.replace('\\', '/').endsWith(suffix) }
        return f.readText()
    }

    @Test
    fun everyEdgeToEdgeMobileScreenEndsAboveTheBottomNavigationBar() {
        val edgeToEdge = mobileSources().filter { it.readText().contains("contentWindowInsets = WindowInsets(0)") }
        assertTrue(edgeToEdge.size >= 20, "expected the edge-to-edge mobile screens, found ${edgeToEdge.size}")
        val missing = edgeToEdge.filterNot { it.readText().contains("navigationBarsPadding()") }.map { it.name }
        assertTrue(missing.isEmpty(), "these screens still let content slide under the bottom navigation bar: $missing")
    }

    @Test
    fun theScreensFromTheBugReportUseTheViewportInsetInsteadOfAnEndSpacer() {
        // Rescue Tools / Full guide WebView: the page ends above the bar, plus the CSS safe-area pad inside the docs.
        val offline = src("ui/mobile/OfflineGuideActivity.kt")
        assertTrue(offline.contains(".navigationBarsPadding()"))
        // Encrypted survival bundle: the scrolling column itself ends above the bar.
        val survival = src("ui/mobile/SurvivalBundleActivity.kt")
        assertTrue(
            survival.contains(".padding(innerPadding)\n                .navigationBarsPadding()\n                .verticalScroll(rememberScrollState())"),
            "the survival settings scroll area must itself end above the navigation bar"
        )
        assertFalse(survival.contains("NavigationBarsSpacer()"))
        // Subscriptions list: the LazyColumn viewport is inset (an end spacer still leaves rows under the translucent bar).
        val subs = src("ui/mobile/SubSettingActivity.kt")
        assertTrue(subs.contains(".navigationBarsPadding()\n                    .verticalScrollbar(lazyListState)"))
        assertFalse(subs.contains("contentPadding = NavigationBarsBottomPadding()"))
        // No mobile screen is left with the old content-only padding or an end spacer.
        mobileSources().forEach { f ->
            val text = f.readText()
            assertFalse(text.contains("contentPadding = NavigationBarsBottomPadding()"), "${f.name} still pads only the list content")
            assertFalse(text.contains("NavigationBarsSpacer()"), "${f.name} still uses an end spacer instead of insetting the viewport")
        }
    }
}
