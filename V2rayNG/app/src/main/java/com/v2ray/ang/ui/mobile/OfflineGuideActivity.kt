package com.v2ray.ang.ui.mobile

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonObject
import com.v2ray.ang.R
import com.v2ray.ang.handler.RescueApplyStore
import com.v2ray.ang.handler.SurvivalBundleCodec
import com.v2ray.ang.handler.SurvivalBundleStore
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * SaeidPG 2.4.9-Spg16: the two offline documentation screens — the full guide
 * (`assets/docs/guide-saeidpg-android.html`, or the optional dynamic `guideHtml` from the encrypted survival
 * bundle) and the data-first Rescue Tools page (`assets/docs/quick-tips.html`).
 *
 * Both pages are loaded as text with [WebView.loadDataWithBaseURL] and a null base URL. The WebView is sealed off
 * the network (`blockNetworkLoads`, `blockNetworkImage`, no file/content access, every external navigation and
 * request refused) so nothing here can make a request or leak an IP or DNS query. JavaScript stays on for the
 * local page scripts and for the small [OfflineBridge] that only copies text to the clipboard, applies a native
 * selection (select/fill only — never connects) and opens the survival settings.
 *
 * Spg16 mobile layout fix: the WebView uses a black background, a device-width viewport (no wide viewport / overview
 * zoom), text autosizing and no horizontal scrollbar, matching the responsive CSS of both documents.
 */
class OfflineGuideActivity : BaseComponentActivity() {

    private val doc by lazy { intent.getStringExtra(EXTRA_DOC).orEmpty() }
    private val titleRes by lazy { intent.getIntExtra(EXTRA_TITLE_RES, R.string.title_about) }
    private val anchor by lazy { intent.getStringExtra(EXTRA_ANCHOR).orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        OfflineDocScreen(
            doc = doc,
            titleRes = titleRes,
            anchor = anchor,
            onBackClick = { finish() },
            onOpenSettings = {
                startActivity(Intent(this, SurvivalBundleActivity::class.java))
            },
            onOpenGuideAnchor = { target ->
                startActivity(
                    OfflineGuideActivity.intent(
                        this,
                        DOC_GUIDE,
                        R.string.title_offline_guide,
                        target
                    )
                )
            }
        )
    }

    companion object {
        const val EXTRA_DOC = "doc"
        const val EXTRA_TITLE_RES = "title_res"
        const val EXTRA_ANCHOR = "anchor"
        const val DOC_GUIDE = "guide-saeidpg-android.html"
        const val DOC_QUICK_TIPS = "quick-tips.html"
        const val DOCS_DIR = "docs"

        /** A launch intent for one bundled document under `assets/docs/`, optionally at an anchor. */
        fun intent(context: Context, doc: String, titleRes: Int, anchor: String? = null): Intent =
            Intent(context, OfflineGuideActivity::class.java)
                .putExtra(EXTRA_DOC, doc)
                .putExtra(EXTRA_TITLE_RES, titleRes)
                .putExtra(EXTRA_ANCHOR, anchor)
    }
}

@Composable
fun OfflineDocScreen(
    doc: String,
    titleRes: Int,
    anchor: String,
    onBackClick: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenGuideAnchor: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleScope = LocalLifecycleOwner.current.lifecycleScope
    var html by remember(doc) { mutableStateOf<String?>(null) }
    LaunchedEffect(doc) {
        html = withContext(Dispatchers.IO) {
            if (doc == OfflineGuideActivity.DOC_GUIDE) {
                SurvivalBundleStore.guideHtml() ?: readDocAsset(context, doc)
            } else {
                readDocAsset(context, doc)
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(titleRes),
                onBackClick = onBackClick,
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings_24dp),
                            contentDescription = stringResource(R.string.title_survival_bundle)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val loaded = html
            if (loaded != null) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(Color.BLACK)
                            overScrollMode = View.OVER_SCROLL_NEVER
                            isHorizontalScrollBarEnabled = false
                            configureOffline(
                                html = loaded,
                                doc = doc,
                                anchor = anchor,
                                scope = lifecycleScope,
                                onOpenSettings = onOpenSettings,
                                onOpenGuideAnchor = onOpenGuideAnchor,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/** Reads one bundled document from `assets/docs/`; a missing file becomes a tiny self-contained message. */
private fun readDocAsset(context: Context, doc: String): String {
    val safeName = doc.substringAfterLast('/')
    return try {
        context.assets.open("${OfflineGuideActivity.DOCS_DIR}/$safeName")
            .use { it.bufferedReader(Charsets.UTF_8).readText() }
    } catch (_: Exception) {
        "<!DOCTYPE html><html lang=\"fa\" dir=\"rtl\"><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">" +
            "<body style=\"margin:0;background:#000;color:#E2E8F0;font-family:sans-serif;padding:24px\">" +
            "سند آفلاین در دسترس نیست.</body></html>"
    }
}

/**
 * Seals the WebView off the network and loads [html] as a local document: no base URL, no file/content access,
 * every network load blocked, and any navigation away from the document refused. Only in-page anchors of the loaded
 * document (`about:blank#…`) and the internal link to the full guide are allowed.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureOffline(
    html: String,
    doc: String,
    anchor: String,
    scope: androidx.lifecycle.LifecycleCoroutineScope,
    onOpenSettings: () -> Unit,
    onOpenGuideAnchor: (String) -> Unit,
) {
    settings.javaScriptEnabled = true
    settings.blockNetworkLoads = true
    settings.blockNetworkImage = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.domStorageEnabled = false
    settings.databaseEnabled = false
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.loadsImagesAutomatically = true
    // Spg16 mobile layout: never lay the page out at a wide desktop viewport, and autosize text for the phone.
    settings.useWideViewPort = false
    settings.loadWithOverviewMode = false
    settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
    settings.setSupportZoom(true)
    settings.builtInZoomControls = false
    settings.displayZoomControls = false
    settings.mediaPlaybackRequiresUserGesture = true

    val appContext = context.applicationContext
    addJavascriptInterface(OfflineBridge(appContext, onOpenSettings, onOpenGuideAnchor), OfflineBridge.NAME)

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url?.toString().orEmpty()
            val guidePrefix = "${OfflineGuideActivity.DOC_GUIDE}#"
            if (url.startsWith(guidePrefix)) {
                onOpenGuideAnchor(url.substringAfter('#').filterAnchor())
                return true
            }
            if (url.startsWith(guidePrefix, ignoreCase = true)) {
                onOpenGuideAnchor(url.substringAfter('#').filterAnchor())
                return true
            }
            // Same-document anchors only; anything external is refused and never fetched.
            return !url.startsWith("about:blank") && !url.startsWith("#")
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url?.toString().orEmpty()
            // The document itself is loaded with loadDataWithBaseURL; any resource request (http/https/file) is
            // answered with an empty, blocked response — nothing leaves the process.
            if (url.startsWith("about:blank") || url.startsWith("data:")) return null
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            val target = view ?: return
            if (doc == OfflineGuideActivity.DOC_QUICK_TIPS) {
                scope.launch {
                    val status = withContext(Dispatchers.IO) { SurvivalBundleStore.status() }
                    val bundle = withContext(Dispatchers.IO) { SurvivalBundleStore.currentBundle() }
                    val statusJson = statusJson(status)
                    target.evaluateJavascript(
                        "window.SpgSetStatus && window.SpgSetStatus(${jsString(statusJson)})",
                        null
                    )
                    if (bundle != null) {
                        val rescueJson = SurvivalBundleCodec.toRescueJson(bundle)
                        target.evaluateJavascript(
                            "window.SpgApplyBundle && window.SpgApplyBundle(${jsString(rescueJson)})",
                            null
                        )
                    }
                }
            } else if (anchor.isNotBlank()) {
                val id = anchor.filterAnchor()
                if (id.isNotEmpty()) {
                    target.evaluateJavascript(
                        "(function(){try{var el=document.getElementById('$id');" +
                            "if(el){el.scrollIntoView({block:'start'});}}catch(e){}})()",
                        null
                    )
                }
            }
        }
    }
    loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
}

private fun String.filterAnchor(): String =
    trim().removePrefix("#").filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64)

private fun statusJson(status: com.v2ray.ang.handler.SurvivalStatus): String {
    val obj = JsonObject()
    obj.addProperty("source", status.source)
    obj.addProperty("sourceLabel", status.sourceLabel)
    obj.addProperty("updatedAt", status.updatedAt)
    obj.addProperty("bundleVersion", status.bundleVersion)
    obj.addProperty("guideVersion", status.guideVersion)
    obj.addProperty("warn", status.warn)
    obj.addProperty("message", status.message)
    return obj.toString()
}

/** Escapes a string as a JavaScript string literal (quotes, backslashes, newlines, line separators). */
private fun jsString(raw: String): String {
    val sb = StringBuilder(raw.length + 16)
    sb.append('"')
    for (ch in raw) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\u2028' -> sb.append("\\u2028")
            '\u2029' -> sb.append("\\u2029")
            else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
        }
    }
    sb.append('"')
    return sb.toString()
}

/**
 * The only bridge the offline documents get. It cannot fetch, read or write files: [copy] puts text on the
 * clipboard, [apply] forwards a validated native selection (select/fill only, never connects), [openSettings] and
 * [openGuide] open the survival settings / the full guide at an anchor.
 */
private class OfflineBridge(
    private val appContext: Context,
    private val onOpenSettings: () -> Unit,
    private val onOpenGuideAnchor: (String) -> Unit,
) {
    @JavascriptInterface
    fun copy(text: String?): Boolean {
        val value = text.orEmpty()
        if (value.isEmpty()) return false
        return try {
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("SaeidPG", value)
            Handler(Looper.getMainLooper()).post { clipboard.setPrimaryClip(clip) }
            true
        } catch (_: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun apply(kind: String?, value: String?): String =
        RescueApplyStore.apply(kind.orEmpty(), value.orEmpty())

    @JavascriptInterface
    fun openSettings() {
        Handler(Looper.getMainLooper()).post { onOpenSettings() }
    }

    @JavascriptInterface
    fun openGuide(anchor: String?) {
        val target = anchor.orEmpty().filterAnchor()
        Handler(Looper.getMainLooper()).post { onOpenGuideAnchor(target) }
    }

    companion object {
        const val NAME = "SpgBridge"
    }
}
