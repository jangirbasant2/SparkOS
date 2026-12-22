package com.deskbot.app.avatar.room.memory

import com.deskbot.app.avatar.room.MemoryNotebookUiState
import com.deskbot.app.avatar.room.NotebookSection
import com.deskbot.app.avatar.room.NotebookSequenceState
import com.deskbot.app.avatar.room.NotebookSpread
import com.deskbot.app.memory.MemorySearchResult
import com.deskbot.app.memory.SparkMemoryUiSnapshot

/**
 * Formats [SparkMemoryUiSnapshot] and optional [MemorySearchResult] query matches into clean,
 * paginated two-page pixel notebook spreads while honoring Fresh Start blank-page isolation.
 */
object MemoryNotebookHelper {

    private const val MAX_LINES_PER_PAGE = 5
    private const val MAX_CHARS_PER_LINE = 32

    fun buildNotebookState(
        snapshot: SparkMemoryUiSnapshot,
        sequenceState: NotebookSequenceState,
        query: String = "",
        section: NotebookSection = NotebookSection.ALL,
        requestedPage: Int = 0,
        searchResult: MemorySearchResult? = null
    ): MemoryNotebookUiState {
        if (snapshot.isFreshStartActive) {
            return MemoryNotebookUiState(
                sequenceState = sequenceState,
                query = query,
                activeSection = section,
                currentPage = 0,
                spreads = listOf(
                    NotebookSpread(
                        leftHeader = "FRESH START MODE",
                        leftLines = listOf(
                            "Fresh Start — Blank Notebook",
                            "(History Safe in Storage)",
                            "",
                            "Use a normal session to view",
                            "or add to long-term notes."
                        ),
                        rightHeader = "SESSION NOTES",
                        rightLines = listOf(
                            "Current session only.",
                            "Facts saved explicitly via",
                            "'remember_fact' remain safely",
                            "stored in Documents/SparkMemory."
                        )
                    )
                ),
                isFreshStartBlank = true,
                subtitle = "Fresh Start Active"
            )
        }

        val cleanQuery = query.trim()
        val factLines = buildFactLines(snapshot, searchResult, cleanQuery)
        val historyLines = buildHistoryLines(snapshot, searchResult, cleanQuery)

        val spreads = when (section) {
            NotebookSection.ALL -> {
                val factPages = paginateLines(factLines, emptyFallback = "No stored facts yet.")
                val histPages = paginateLines(historyLines, emptyFallback = "No compressed history yet.")
                val count = maxOf(factPages.size, histPages.size)
                List(count) { idx ->
                    NotebookSpread(
                        leftHeader = if (cleanQuery.isNotEmpty()) "MATCHED FACTS (${idx + 1})" else "CORE FACTS (${snapshot.facts.size})",
                        leftLines = factPages.getOrElse(idx) { listOf("—") },
                        rightHeader = if (cleanQuery.isNotEmpty()) "HISTORY MATCHES (${idx + 1})" else "COMPRESSED HISTORY",
                        rightLines = histPages.getOrElse(idx) { listOf("—") }
                    )
                }
            }

            NotebookSection.FACTS -> {
                val pages = paginateLines(factLines, emptyFallback = "No matching facts found.")
                val spreadCount = ((pages.size + 1) / 2).coerceAtLeast(1)
                List(spreadCount) { idx ->
                    val leftIdx = idx * 2
                    val rightIdx = leftIdx + 1
                    NotebookSpread(
                        leftHeader = "CORE FACTS · P.${leftIdx + 1}",
                        leftLines = pages.getOrElse(leftIdx) { listOf("—") },
                        rightHeader = "CORE FACTS · P.${rightIdx + 1}",
                        rightLines = pages.getOrElse(rightIdx) { listOf("— end of facts —") }
                    )
                }
            }

            NotebookSection.HISTORY -> {
                val pages = paginateLines(historyLines, emptyFallback = "No history summary yet.")
                val spreadCount = ((pages.size + 1) / 2).coerceAtLeast(1)
                List(spreadCount) { idx ->
                    val leftIdx = idx * 2
                    val rightIdx = leftIdx + 1
                    NotebookSpread(
                        leftHeader = "HISTORY · P.${leftIdx + 1}",
                        leftLines = pages.getOrElse(leftIdx) { listOf("—") },
                        rightHeader = "HISTORY · P.${rightIdx + 1}",
                        rightLines = pages.getOrElse(rightIdx) { listOf("— end of history —") }
                    )
                }
            }
        }

        val safePage = requestedPage.coerceIn(0, (spreads.size - 1).coerceAtLeast(0))
        val sub = if (cleanQuery.isNotBlank()) {
            "Query: \"$cleanQuery\" (${snapshot.sessionCount} sessions)"
        } else {
            "${snapshot.facts.size} facts · ${snapshot.sessionCount} sessions"
        }

        return MemoryNotebookUiState(
            sequenceState = sequenceState,
            query = cleanQuery,
            activeSection = section,
            currentPage = safePage,
            spreads = spreads,
            isFreshStartBlank = false,
            subtitle = sub
        )
    }

    private fun buildFactLines(
        snapshot: SparkMemoryUiSnapshot,
        searchResult: MemorySearchResult?,
        cleanQuery: String
    ): List<String> {
        val rawFacts = if (cleanQuery.isNotEmpty() && searchResult != null && searchResult.matchingFacts.isNotEmpty()) {
            searchResult.matchingFacts
        } else if (cleanQuery.isNotEmpty()) {
            val lq = cleanQuery.lowercase()
            snapshot.facts.filter { it.fact.lowercase().contains(lq) || it.category.lowercase().contains(lq) }
        } else {
            snapshot.facts
        }

        if (rawFacts.isEmpty()) {
            return if (cleanQuery.isNotEmpty()) {
                listOf("No core facts matched '$cleanQuery'.")
            } else {
                listOf("No core facts saved yet.", "Say 'Remember that...' in Voice", "to save durable facts here.")
            }
        }

        val out = ArrayList<String>()
        for (fact in rawFacts.reversed()) {
            val bullet = "[${fact.category.take(8)}] ${fact.fact}"
            out.addAll(wrapText(bullet, MAX_CHARS_PER_LINE))
        }
        return out
    }

    private fun buildHistoryLines(
        snapshot: SparkMemoryUiSnapshot,
        searchResult: MemorySearchResult?,
        cleanQuery: String
    ): List<String> {
        val out = ArrayList<String>()
        if (cleanQuery.isNotEmpty() && searchResult != null) {
            if (searchResult.historyExcerpts.isNotEmpty()) {
                for (ex in searchResult.historyExcerpts) {
                    out.addAll(wrapText("• ${cleanMarkdownLine(ex)}", MAX_CHARS_PER_LINE))
                }
            }
            if (searchResult.sessionExcerpts.isNotEmpty()) {
                for (ex in searchResult.sessionExcerpts) {
                    out.addAll(wrapText("» ${cleanMarkdownLine(ex)}", MAX_CHARS_PER_LINE))
                }
            }
            if (out.isEmpty()) {
                out.add("No history matches for '$cleanQuery'.")
            }
            return out
        }

        val md = snapshot.compressedHistoryMarkdown.trim()
        if (md.isBlank()) {
            return listOf("No compressed history yet.", "Past conversations auto-compress", "into Documents/SparkMemory.")
        }

        val cleaned = md.lines()
            .map { cleanMarkdownLine(it) }
            .filter { it.isNotBlank() && !it.startsWith("# Spark Compressed") }
        for (line in cleaned) {
            out.addAll(wrapText(line, MAX_CHARS_PER_LINE))
        }
        return if (out.isEmpty()) listOf("History summary ready.") else out
    }

    private fun cleanMarkdownLine(raw: String): String {
        return raw.trim()
            .removePrefix("## ")
            .removePrefix("# ")
            .replace("**", "")
            .trim()
    }

    private fun wrapText(text: String, width: Int): List<String> {
        val trimmed = text.trim()
        if (trimmed.length <= width) return listOf(trimmed)
        val lines = ArrayList<String>()
        var remaining = trimmed
        while (remaining.length > width) {
            val splitAt = remaining.lastIndexOf(' ', width).let { if (it <= 4) width else it }
            lines.add(remaining.substring(0, splitAt).trimEnd())
            remaining = remaining.substring(splitAt).trimStart()
        }
        if (remaining.isNotEmpty()) {
            lines.add(remaining)
        }
        return lines
    }

    private fun paginateLines(lines: List<String>, emptyFallback: String): List<List<String>> {
        if (lines.isEmpty()) return listOf(listOf(emptyFallback))
        val pages = ArrayList<List<String>>()
        var i = 0
        while (i < lines.size) {
            val end = (i + MAX_LINES_PER_PAGE).coerceAtMost(lines.size)
            pages.add(lines.subList(i, end))
            i = end
        }
        return pages
    }
}
