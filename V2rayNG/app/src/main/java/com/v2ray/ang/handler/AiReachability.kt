package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * SaeidPG 2.4.9-Spg12: the opt-in AI services reachability check of Diagnostics — does ChatGPT / Claude / Gemini
 * answer **through the active tunnel**?
 *
 * Zero-leak guarantee: every probe is dialled through the app's local proxy port on the loopback address
 * (`AppConfig.LOOPBACK`) with `Proxy.Type.HTTP`, and the proxy is the only route this object builds — there is no
 * direct client and no fallback here. A probe with no local proxy port (nothing connected) makes no request at all
 * and reports [Status.ERROR]; the screen offers the check only while the service runs.
 *
 * How the three answers are told apart ([classify]):
 *  - 2xx / 3xx → [Status.REACHABLE]: the service answered through the tunnel.
 *  - 4xx (403, 451, 429 …) → [Status.BLOCKED]: the service answered but refused — e.g. Cloudflare flagging the exit
 *    IP or the exit country (Claude answers 403 to some data-centre ranges), not necessarily a blocked network.
 *  - anything else, or no answer at all (timeout, reset, TLS failure) → [Status.ERROR].
 */
object AiReachability {

    enum class Status { REACHABLE, BLOCKED, ERROR }

    data class Result(
        /** Short service name shown on screen: ChatGPT, Claude, Gemini (else the host). */
        val service: String,
        val url: String,
        val status: Status,
        /** The HTTP status code answered through the tunnel; null when nothing answered. */
        val httpCode: Int? = null,
    )

    private const val TIMEOUT_SECONDS = 8L

    /** The name a check URL is shown under: the well-known services by name, any other URL by its host. */
    fun serviceName(url: String): String {
        val host = runCatching { URL(url).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return url
        return when {
            host == "chatgpt.com" || host.endsWith(".chatgpt.com") || host == "chat.openai.com" -> "ChatGPT"
            host == "claude.ai" || host.endsWith(".claude.ai") -> "Claude"
            host == "gemini.google.com" -> "Gemini"
            else -> host
        }
    }

    /** 2xx/3xx reachable; 4xx answered but refused (blocked); no code or 5xx is an error. */
    fun classify(httpCode: Int?): Status = when {
        httpCode == null -> Status.ERROR
        httpCode in 200..399 -> Status.REACHABLE
        httpCode in 400..499 -> Status.BLOCKED
        else -> Status.ERROR
    }

    /** A probe needs the local proxy port of the running tunnel; without one nothing is probed. */
    fun canProbe(proxyPort: Int): Boolean = proxyPort > 0

    /**
     * The one client this object builds: an HTTP proxy on the loopback tunnel port. The hostname is sent in the
     * CONNECT request to that proxy, so even DNS for the target is resolved by the core inside the tunnel.
     */
    private fun tunnelClient(proxyPort: Int, username: String?, password: String?): OkHttpClient {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(AppConfig.LOOPBACK, proxyPort))
        val builder = OkHttpClient.Builder()
            .proxy(proxy)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS + 4, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
        if (!username.isNullOrBlank() && !password.isNullOrBlank()) {
            val credential = Credentials.basic(username, password)
            builder.proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null
                else response.request.newBuilder().header("Proxy-Authorization", credential).build()
            }
        }
        return builder.build()
    }

    /** Probes [url] through the tunnel on [proxyPort]; never direct. Without a proxy port nothing is sent. */
    suspend fun probe(
        proxyPort: Int,
        url: String,
        username: String? = null,
        password: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val service = serviceName(url)
        if (!canProbe(proxyPort) || !ProbeEndpoints.isValidProbeUrl(url)) {
            return@withContext Result(service, url, Status.ERROR, null)
        }
        try {
            val request = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache")
                .build()
            tunnelClient(proxyPort, username, password).newCall(request).execute().use { response ->
                Result(service, url, classify(response.code), response.code)
            }
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "AiReachability: ${e.javaClass.simpleName} on ${serviceName(url)}")
            Result(service, url, Status.ERROR, null)
        }
    }

    /** Runs every valid HTTPS check URL through the tunnel, one after another, in list order. */
    suspend fun checkAll(
        proxyPort: Int,
        urls: List<String>,
        username: String? = null,
        password: String? = null,
    ): List<Result> = urls.filter { ProbeEndpoints.isValidProbeUrl(it) }.map { probe(proxyPort, it, username, password) }

    /** All three reachable → true; used for the short verdict line of the card. */
    fun allReachable(results: List<Result>): Boolean =
        results.isNotEmpty() && results.all { it.status == Status.REACHABLE }
}
