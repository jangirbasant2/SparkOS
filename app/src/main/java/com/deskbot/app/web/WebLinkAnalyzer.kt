package com.deskbot.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Hybrid Live Web Link & Portfolio Analyzer (Phase 5.7).
 *
 * 1. Normalizes bare domains (`"allbasant.tech"` -> `"https://allbasant.tech"`).
 * 2. Primary extractor: Sandboxed off-screen Android [WebView] with JS/DOM storage enabled,
 *    blocking heavy images while allowing full SPA/React/Three.js hydration (~1.4s), then
 *    extracting DOM titles, meta descriptions, headings, nav items, visible innerText, image alts,
 *    and links cleanly inside `try/finally { destroy() }`.
 * 3. Fast fallback: [OkHttpClient] HTTP fetch + regex/entity-decoded HTML text extraction when
 *    WebView is unavailable or times out.
 * 4. Optional multi-page crawl for up to 2 key internal routes (`/projects`, `/about`, etc.).
 */
class WebLinkAnalyzer(
    context: Context?,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val appContext = context?.applicationContext

    suspend fun analyzeUrl(
        rawUrl: String,
        focus: String = "",
        includeSubpages: Boolean? = null,
        onStatus: (String) -> Unit = {}
    ): WebAnalysisResult {
        val startedMs = SystemClock.uptimeMillis()
        val normalized = normalizeUrl(rawUrl)
            ?: return WebAnalysisResult(
                requestedUrl = rawUrl,
                normalizedUrl = rawUrl,
                durationMs = 0L,
                errorMessage = "Invalid or unsupported URL: '$rawUrl'. Please provide an http/https domain like allbasant.tech."
            )

        val hostLabel = runCatching { URI(normalized).host?.removePrefix("www.") ?: normalized }.getOrDefault(normalized)
        onStatus("SPARK: READING $hostLabel...")
        Log.i(TAG, "Analyzing URL=$normalized (focus='$focus')")

        var primary = if (appContext != null) {
            runCatching { extractWithOffscreenWebView(normalized) }.getOrNull()
        } else {
            null
        }

        if (primary == null || primary.errorMessage != null || (primary.mainText.length < 40 && primary.title.isBlank())) {
            val httpResult = extractViaHttpFallback(normalized)
            if (httpResult.errorMessage == null && (primary == null || httpResult.mainText.length > primary.mainText.length)) {
                primary = httpResult
            } else if (primary == null) {
                primary = httpResult
            }
        }

        val shouldCrawl = includeSubpages ?: focusNeedsMultiPageCrawl(focus)
        val finalResult = if (shouldCrawl && primary.errorMessage == null && primary.links.isNotEmpty()) {
            val candidates = extractInternalCandidateUrls(primary.finalUrl, primary.links, maxCount = 2)
            val subSummaries = ArrayList<WebSubpageSummary>()
            for (subUrl in candidates) {
                val subHost = runCatching { URI(subUrl).path.ifBlank { subUrl } }.getOrDefault(subUrl)
                onStatus("SPARK: CRAWLING $hostLabel$subHost...")
                val subRes = if (appContext != null) {
                    runCatching { extractWithOffscreenWebView(subUrl, timeoutMs = 6_500L, hydrateDelayMs = 1_100L) }.getOrNull()
                } else {
                    null
                } ?: extractViaHttpFallback(subUrl)
                if (subRes.errorMessage == null && (subRes.mainText.isNotBlank() || subRes.headings.isNotEmpty())) {
                    subSummaries.add(
                        WebSubpageSummary(
                            url = subRes.finalUrl,
                            title = subRes.title,
                            headings = subRes.headings,
                            textExcerpt = subRes.mainText.take(1_800)
                        )
                    )
                }
            }
            primary.copy(
                crawledSubpages = subSummaries,
                durationMs = (SystemClock.uptimeMillis() - startedMs).coerceAtLeast(1L)
            )
        } else {
            primary.copy(
                durationMs = (SystemClock.uptimeMillis() - startedMs).coerceAtLeast(1L)
            )
        }

        Log.i(
            TAG,
            "Analyzed ${finalResult.finalUrl} via ${finalResult.extractorUsed} in ${finalResult.durationMs}ms " +
                "(title='${finalResult.title.take(40)}', chars=${finalResult.mainText.length}, subpages=${finalResult.crawledSubpages.size}, err=${finalResult.errorMessage ?: "none"})"
        )
        return finalResult
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractWithOffscreenWebView(
        url: String,
        timeoutMs: Long = 8_500L,
        hydrateDelayMs: Long = 1_450L
    ): WebAnalysisResult? {
        val ctx = appContext ?: return null
        return withContext(Dispatchers.Main) {
            var webView: WebView? = null
            try {
                webView = WebView(ctx).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        blockNetworkImage = true
                        loadsImagesAutomatically = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        userAgentString = DESKTOP_USER_AGENT
                    }
                }

                val activeView = webView
                var finishedFinalUrl = url
                var loadError: String? = null

                val loaded = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        var resumed = false
                        activeView.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val scheme = request?.url?.scheme?.lowercase(Locale.US) ?: ""
                                return scheme != "http" && scheme != "https"
                            }

                            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                if (!loadedUrl.isNullOrBlank()) {
                                    finishedFinalUrl = loadedUrl
                                }
                                if (!resumed && cont.isActive) {
                                    resumed = true
                                    cont.resume(true)
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loadError = error?.description?.toString() ?: "Page load error"
                                    if (!resumed && cont.isActive) {
                                        resumed = true
                                        cont.resume(false)
                                    }
                                }
                            }
                        }
                        activeView.loadUrl(url)
                    }
                }

                if (loaded == null || !loaded || loadError != null) {
                    return@withContext WebAnalysisResult(
                        requestedUrl = url,
                        normalizedUrl = url,
                        finalUrl = finishedFinalUrl,
                        extractorUsed = "WEBVIEW",
                        errorMessage = loadError ?: "Timed out loading $url"
                    )
                }

                // Allow React / Next / Vue / Three.js client hydration to settle cleanly
                delay(hydrateDelayMs)

                val domJsonRaw = withTimeoutOrNull(2_500L) {
                    suspendCancellableCoroutine<String?> { cont ->
                        activeView.evaluateJavascript(DOM_EXTRACTOR_JS) { raw ->
                            if (cont.isActive) cont.resume(raw)
                        }
                    }
                } ?: return@withContext null

                parseWebViewJsonResult(url, finishedFinalUrl, domJsonRaw)
            } catch (ex: Throwable) {
                Log.w(TAG, "WebView extraction failed for $url: ${ex.message}")
                null
            } finally {
                runCatching {
                    webView?.stopLoading()
                    webView?.loadUrl("about:blank")
                    webView?.destroy()
                }
            }
        }
    }

    private suspend fun extractViaHttpFallback(url: String): WebAnalysisResult = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,*/*")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WebAnalysisResult(
                        requestedUrl = url,
                        normalizedUrl = url,
                        finalUrl = resp.request.url.toString(),
                        extractorUsed = "HTTP_FALLBACK",
                        errorMessage = "HTTP ${resp.code} fetching ${resp.request.url}"
                    )
                }
                val bodyHtml = resp.body?.string().orEmpty()
                parseHtmlDocument(
                    requestedUrl = url,
                    finalUrl = resp.request.url.toString(),
                    html = bodyHtml
                ).copy(extractorUsed = "HTTP_FALLBACK")
            }
        } catch (ex: Exception) {
            WebAnalysisResult(
                requestedUrl = url,
                normalizedUrl = url,
                extractorUsed = "HTTP_FALLBACK",
                errorMessage = ex.message ?: "Network error fetching $url"
            )
        }
    }

    companion object {
        private const val TAG = "SparkWeb"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; SparkCompanion) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val DOM_EXTRACTOR_JS = """
            (function() {
              try {
                var title = document.title || '';
                var metaDescEl = document.querySelector('meta[name="description"]');
                var ogDescEl = document.querySelector('meta[property="og:description"]');
                var headings = Array.from(document.querySelectorAll('h1, h2, h3'))
                  .map(function(e){ return (e.innerText || e.textContent || '').replace(/\s+/g,' ').trim(); })
                  .filter(Boolean).slice(0, 30);
                var navItems = Array.from(document.querySelectorAll('nav a, header a'))
                  .map(function(e){ return (e.innerText || e.textContent || '').replace(/\s+/g,' ').trim(); })
                  .filter(Boolean).slice(0, 20);
                var alts = Array.from(document.querySelectorAll('img[alt]'))
                  .map(function(e){ return (e.getAttribute('alt') || '').trim(); })
                  .filter(Boolean).slice(0, 20);
                var links = Array.from(document.querySelectorAll('a[href]')).map(function(a) {
                  return {
                    text: (a.innerText || a.textContent || '').replace(/\s+/g,' ').trim().slice(0, 80),
                    href: a.href || ''
                  };
                }).filter(function(l){ return l.href && /^https?:\/\//i.test(l.href); }).slice(0, 40);
                var bodyText = ((document.body && document.body.innerText) || '').replace(/\n{3,}/g, '\n\n').trim().slice(0, 11000);
                return JSON.stringify({
                  title: title,
                  metaDescription: metaDescEl ? (metaDescEl.getAttribute('content') || '') : '',
                  ogDescription: ogDescEl ? (ogDescEl.getAttribute('content') || '') : '',
                  headings: headings,
                  navItems: navItems,
                  imageAlts: alts,
                  links: links,
                  mainText: bodyText
                });
              } catch(err) {
                return JSON.stringify({ error: String(err) });
              }
            })();
        """.trimIndent()

        /**
         * Normalizes domains like `"allbasant.tech"` or `"www.example.com/"` into safe `https://` URLs.
         */
        fun normalizeUrl(rawInput: String): String? {
            var clean = rawInput.trim()
                .trim('"', '\'', '<', '>', '(', ')', '[', ']')
                .trimEnd('.', ',', ';', '!')
            if (clean.isEmpty()) return null

            // Check explicit dangerous / non-http schemes
            val colonIdx = clean.indexOf(':')
            if (colonIdx > 0 && !clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                val beforeColon = clean.substring(0, colonIdx)
                if (beforeColon.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
                    return null
                }
            }

            if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                clean = "https://$clean"
            }

            return runCatching {
                val uri = URI(clean)
                val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
                val host = uri.host ?: return null
                if ((scheme != "http" && scheme != "https") || !host.contains('.')) return null
                uri.toString()
            }.getOrNull()
        }

        fun focusNeedsMultiPageCrawl(focus: String): Boolean {
            val l = focus.lowercase(Locale.US)
            return l.contains("full") || l.contains("all page") || l.contains("audit") ||
                l.contains("multi") || l.contains("entire") || l.contains("crawl") ||
                l.contains("portfolio") || l.contains("projects")
        }

        fun extractInternalCandidateUrls(
            baseUrl: String,
            links: List<WebLinkEntry>,
            maxCount: Int = 2
        ): List<String> {
            val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
            val baseHost = baseUri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return emptyList()
            val baseNormalized = baseUrl.trimEnd('/')
            val priorityHints = listOf("project", "about", "work", "experience", "portfolio", "skill", "case")

            return links.asSequence()
                .mapNotNull { entry ->
                    runCatching {
                        val u = URI(entry.href)
                        val host = u.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return@runCatching null
                        if (host != baseHost) return@runCatching null
                        val cleanNoFrag = URI(u.scheme, u.userInfo, u.host, u.port, u.path, u.query, null).toString()
                        if (cleanNoFrag.trimEnd('/') == baseNormalized) return@runCatching null
                        if (cleanNoFrag.endsWith(".pdf", true) || cleanNoFrag.endsWith(".png", true)) return@runCatching null
                        cleanNoFrag to (entry.text + " " + u.path.orEmpty()).lowercase(Locale.US)
                    }.getOrNull()
                }
                .distinctBy { it.first.trimEnd('/') }
                .sortedByDescending { (_, hint) ->
                    priorityHints.count { hint.contains(it) }
                }
                .take(maxCount)
                .map { it.first }
                .toList()
        }

        fun parseWebViewJsonResult(
            requestedUrl: String,
            finalUrl: String,
            rawJsReturn: String
        ): WebAnalysisResult? {
            // evaluateJavascript returns a JSON-encoded string literal like "\"{...}\""
            val unwrapped = runCatching {
                if (rawJsReturn.startsWith("\"")) {
                    JSONObject("{\"v\":$rawJsReturn}").getString("v")
                } else {
                    rawJsReturn
                }
            }.getOrNull() ?: return null

            val obj = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
            if (obj.has("error") && obj.optString("mainText").isBlank()) return null

            val headings = jsonStrings(obj.optJSONArray("headings"))
            val navItems = jsonStrings(obj.optJSONArray("navItems"))
            val alts = jsonStrings(obj.optJSONArray("imageAlts"))
            val linksArr = obj.optJSONArray("links")
            val links = ArrayList<WebLinkEntry>()
            if (linksArr != null) {
                for (i in 0 until linksArr.length()) {
                    val item = linksArr.optJSONObject(i) ?: continue
                    val href = item.optString("href", "").trim()
                    if (href.isNotEmpty()) {
                        links.add(WebLinkEntry(item.optString("text", "").trim(), href))
                    }
                }
            }

            return WebAnalysisResult(
                requestedUrl = requestedUrl,
                normalizedUrl = requestedUrl,
                finalUrl = finalUrl,
                title = obj.optString("title", "").trim(),
                metaDescription = obj.optString("metaDescription", "").trim(),
                ogDescription = obj.optString("ogDescription", "").trim(),
                headings = headings,
                navItems = navItems,
                mainText = obj.optString("mainText", "").trim(),
                imageAlts = alts,
                links = links,
                extractorUsed = "WEBVIEW"
            )
        }

        fun parseHtmlDocument(
            requestedUrl: String,
            finalUrl: String = requestedUrl,
            html: String
        ): WebAnalysisResult {
            val noScripts = html
                .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
                .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
                .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")

            val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(noScripts)?.groupValues?.get(1)
                ?.let { decodeHtmlEntities(stripTags(it)) }
                .orEmpty()

            val metaDesc = Regex("(?is)<meta[^>]+name=[\"']description[\"'][^>]+content=[\"'](.*?)[\"'][^>]*>")
                .find(noScripts)?.groupValues?.get(1)?.let(::decodeHtmlEntities).orEmpty()
                .ifBlank {
                    Regex("(?is)<meta[^>]+content=[\"'](.*?)[\"'][^>]+name=[\"']description[\"'][^>]*>")
                        .find(noScripts)?.groupValues?.get(1)?.let(::decodeHtmlEntities).orEmpty()
                }

            val ogDesc = Regex("(?is)<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"'](.*?)[\"'][^>]*>")
                .find(noScripts)?.groupValues?.get(1)?.let(::decodeHtmlEntities).orEmpty()

            val headings = Regex("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>")
                .findAll(noScripts)
                .map { decodeHtmlEntities(stripTags(it.groupValues[1])).trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(30)
                .toList()

            val alts = Regex("(?is)<img[^>]+alt=[\"'](.*?)[\"'][^>]*>")
                .findAll(noScripts)
                .map { decodeHtmlEntities(it.groupValues[1]).trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(20)
                .toList()

            val links = Regex("(?is)<a[^>]+href=[\"']([^\"'#][^\"']*)[\"'][^>]*>(.*?)</a>")
                .findAll(noScripts)
                .mapNotNull { m ->
                    val rawHref = m.groupValues[1].trim()
                    val resolvedHref = resolveHref(finalUrl, rawHref) ?: return@mapNotNull null
                    val linkText = decodeHtmlEntities(stripTags(m.groupValues[2])).trim()
                    WebLinkEntry(text = linkText.take(80), href = resolvedHref)
                }
                .distinctBy { it.href }
                .take(40)
                .toList()

            val bodyRaw = Regex("(?is)<body[^>]*>(.*)</body>").find(noScripts)?.groupValues?.get(1) ?: noScripts
            val bodyText = decodeHtmlEntities(
                bodyRaw
                    .replace(Regex("(?is)</(p|div|li|h[1-6]|tr|section|article)>"), "\n")
                    .replace(Regex("(?is)<br\\s*/?>"), "\n")
                    .let(::stripTags)
            )
                .lines()
                .map { it.replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .take(10_500)

            return WebAnalysisResult(
                requestedUrl = requestedUrl,
                normalizedUrl = requestedUrl,
                finalUrl = finalUrl,
                title = title.trim(),
                metaDescription = metaDesc.trim(),
                ogDescription = ogDesc.trim(),
                headings = headings,
                navItems = links.take(10).map { it.text }.filter { it.isNotBlank() },
                mainText = bodyText,
                imageAlts = alts,
                links = links,
                extractorUsed = "HTTP_FALLBACK"
            )
        }

        private fun jsonStrings(arr: org.json.JSONArray?): List<String> {
            if (arr == null) return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) out.add(s)
            }
            return out
        }

        private fun stripTags(s: String): String = s.replace(Regex("(?is)<[^>]+>"), " ")

        private fun decodeHtmlEntities(s: String): String {
            return s
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        private fun resolveHref(baseUrl: String, href: String): String? {
            if (href.startsWith("mailto:", true) || href.startsWith("javascript:", true)) return null
            return runCatching {
                val resolved = URI(baseUrl).resolve(href).toString()
                if (resolved.startsWith("http://", true) || resolved.startsWith("https://", true)) resolved else null
            }.getOrNull()
        }
    }
}
