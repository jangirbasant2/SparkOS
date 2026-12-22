package com.deskbot.app.web

import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured rendered website extraction returned by [WebLinkAnalyzer] for Spark's
 * live portfolio, website, code, or design critique.
 */
data class WebAnalysisResult(
    val requestedUrl: String,
    val normalizedUrl: String,
    val finalUrl: String = normalizedUrl,
    val title: String = "",
    val metaDescription: String = "",
    val ogDescription: String = "",
    val headings: List<String> = emptyList(),
    val navItems: List<String> = emptyList(),
    val mainText: String = "",
    val imageAlts: List<String> = emptyList(),
    val links: List<WebLinkEntry> = emptyList(),
    val crawledSubpages: List<WebSubpageSummary> = emptyList(),
    val extractorUsed: String = "WEBVIEW",
    val durationMs: Long = 0L,
    val errorMessage: String? = null
) {
    fun toPromptJson(): JSONObject {
        val out = JSONObject()
            .put("status", if (errorMessage == null) "ok" else "error")
            .put("requested_url", requestedUrl)
            .put("url", finalUrl)
            .put("extractor", extractorUsed)
            .put("duration_ms", durationMs)
        if (errorMessage != null) {
            out.put("error", errorMessage)
            return out
        }

        out.put("title", title.take(300))
        if (metaDescription.isNotBlank()) out.put("meta_description", metaDescription.take(500))
        if (ogDescription.isNotBlank() && ogDescription != metaDescription) {
            out.put("og_description", ogDescription.take(500))
        }

        val hArr = JSONArray()
        headings.take(28).forEach { hArr.put(it.take(180)) }
        out.put("headings", hArr)

        val navArr = JSONArray()
        navItems.take(20).forEach { navArr.put(it.take(80)) }
        out.put("nav_items", navArr)

        val altArr = JSONArray()
        imageAlts.take(20).forEach { altArr.put(it.take(140)) }
        if (altArr.length() > 0) out.put("image_alts", altArr)

        val linkArr = JSONArray()
        links.take(25).forEach { entry ->
            linkArr.put(JSONObject().put("text", entry.text.take(80)).put("href", entry.href.take(260)))
        }
        out.put("key_links", linkArr)

        // Cap visible body text cleanly so total JSON payload fits safely inside Live toolResponse
        val bodyCap = if (crawledSubpages.isEmpty()) 7_200 else 5_200
        out.put("rendered_text", mainText.take(bodyCap))

        if (crawledSubpages.isNotEmpty()) {
            val subArr = JSONArray()
            crawledSubpages.take(3).forEach { sub ->
                subArr.put(
                    JSONObject()
                        .put("url", sub.url)
                        .put("title", sub.title.take(140))
                        .put("headings", JSONArray(sub.headings.take(10)))
                        .put("excerpt", sub.textExcerpt.take(1_600))
                )
            }
            out.put("crawled_subpages", subArr)
        }
        return out
    }
}

data class WebLinkEntry(
    val text: String,
    val href: String
)

data class WebSubpageSummary(
    val url: String,
    val title: String,
    val headings: List<String>,
    val textExcerpt: String
)
