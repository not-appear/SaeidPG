package com.v2ray.ang.ui.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import java.io.ByteArrayInputStream

/**
 * SaeidPG 2.4.9-Spg15: the two offline documentation screens of About — the full guide
 * (`assets/docs/guide-saeidpg-android.html`) and the short emergency notes (`assets/docs/quick-tips.html`).
 *
 * Both pages are bundled in the APK and read as text from the assets, then handed to the WebView with
 * [WebView.loadDataWithBaseURL] and a null base URL. The WebView is sealed off from the network: network loads are
 * blocked at the WebView level (`blockNetworkLoads`), file and content access are off, and the client refuses every
 * navigation outside the loaded document — so nothing here can make a request or leak an IP or DNS query.
 * JavaScript stays on only for the local in-page search, the table of contents and the collapsible sections of the
 * bundled HTML; no page ever calls out.
 */
class OfflineGuideActivity : BaseComponentActivity() {

    private val doc by lazy { intent.getStringExtra(EXTRA_DOC).orEmpty() }
    private val titleRes by lazy { intent.getIntExtra(EXTRA_TITLE_RES, R.string.title_about) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        OfflineDocScreen(doc = doc, titleRes = titleRes, onBackClick = { finish() })
    }

    companion object {
        const val EXTRA_DOC = "doc"
        const val EXTRA_TITLE_RES = "title_res"
        const val DOC_GUIDE = "guide-saeidpg-android.html"
        const val DOC_QUICK_TIPS = "quick-tips.html"
        const val DOCS_DIR = "docs"

        /** A launch intent for one bundled document under `assets/docs/`. */
        fun intent(context: Context, doc: String, titleRes: Int): Intent =
            Intent(context, OfflineGuideActivity::class.java)
                .putExtra(EXTRA_DOC, doc)
                .putExtra(EXTRA_TITLE_RES, titleRes)
    }
}

@Composable
fun OfflineDocScreen(doc: String, titleRes: Int, onBackClick: () -> Unit) {
    val context = LocalContext.current
    val html = remember(doc) { readDocAsset(context, doc) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(titleRes),
                onBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(0)
                        configureOffline(html)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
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
            "<body style=\"background:#0B0F14;color:#E2E8F0;font-family:sans-serif;padding:24px\">" +
            "سند آفلاین در دسترس نیست.</body></html>"
    }
}

/**
 * Seals the WebView off the network and loads [html] as a local document: no base URL, no file/content access,
 * every network load blocked, and any navigation away from the document refused. Only in-page anchors of the loaded
 * document (`about:blank#…`) are allowed.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureOffline(html: String) {
    settings.javaScriptEnabled = true
    settings.blockNetworkLoads = true
    settings.blockNetworkImage = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.domStorageEnabled = false
    settings.databaseEnabled = false
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.loadsImagesAutomatically = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = false
    settings.displayZoomControls = false
    settings.mediaPlaybackRequiresUserGesture = true
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url?.toString().orEmpty()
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
    }
    loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
}
