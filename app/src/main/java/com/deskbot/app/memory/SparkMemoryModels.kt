package com.deskbot.app.memory

/**
 * Durable personal fact persisted in `core_facts.json`.
 */
data class MemoryFact(
    val id: String,
    val category: String,
    val fact: String,
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs
)

/**
 * Single conversation/tool entry persisted line-by-line in `sessions/session_YYYYMMDD_HHMMSS.jsonl`.
 */
data class MemoryTranscriptEntry(
    val timestampIso: String,
    val role: String,
    val text: String,
    val freshStart: Boolean = false
)

/**
 * Local search match result returned to the `search_memory` Gemini Live tool.
 */
data class MemorySearchResult(
    val query: String,
    val matchingFacts: List<MemoryFact>,
    val historyExcerpts: List<String>,
    val sessionExcerpts: List<String>
)

/**
 * Output produced by either Gemini REST compression or deterministic local fallback summarization.
 */
data class MemoryCompressionOutput(
    val extractedFacts: List<Pair<String, String>>,
    val sessionSummary: String,
    val rolledHistoryMarkdown: String
)

/**
 * UI-ready snapshot displayed inside Settings -> Spark Memory.
 */
data class SparkMemoryUiSnapshot(
    val folderPathLabel: String = "Documents/SparkMemory",
    val mirrorPathLabel: String = "",
    val facts: List<MemoryFact> = emptyList(),
    val compressedHistoryMarkdown: String = "",
    val sessionCount: Int = 0,
    val isFreshStartActive: Boolean = false,
    val isCompressing: Boolean = false,
    val lastCompressionNote: String = ""
)
