package com.deskbot.app.memory

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Manages Spark's durable phone-storage memory (`Documents/SparkMemory/` + external mirror):
 * - `core_facts.json` (deduplicated user preferences, people, routines, projects, jokes)
 * - `compressed_history.md` (rolling chronological summary kept bounded for ~1,800-2,500 token prompts)
 * - `sessions/session_YYYYMMDD_HHMMSS.jsonl` (incremental raw transcript logs for normal sessions)
 *
 * Strictly enforces:
 * - Normal "New Session": ALWAYS loads historical facts + compressed history + latest session digest.
 * - "Fresh Start" (Single-Session Clean Slate ONLY): loads ZERO historical context for this session,
 *   isolates casual chat from permanent history, allows explicit `remember_fact`, and NEVER deletes
 *   or alters permanent disk memory (so the next Normal session loads full history again).
 */
class SparkMemoryManager(
    private val storage: MemoryStorageBackend,
    private val summarizationClient: MemorySummarizationClient = GeminiMemorySummarizationClient(),
    private val apiKeyProvider: () -> String = { "" },
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val compressMutex = Mutex()

    private val _uiSnapshot = MutableStateFlow(
        SparkMemoryUiSnapshot(
            folderPathLabel = storage.folderDisplayPath,
            mirrorPathLabel = storage.mirrorDisplayPath
        )
    )
    val uiSnapshot: StateFlow<SparkMemoryUiSnapshot> = _uiSnapshot.asStateFlow()

    @Volatile
    var isFreshStartSession: Boolean = false
        private set

    private var activeSessionFile: String? = null
    private val uncompactedTranscript = StringBuilder()

    init {
        initializeStorageAndLoad()
    }

    private fun initializeStorageAndLoad() {
        storage.ensureInitialized()
        if (storage.readText(CORE_FACTS_FILE).isNullOrBlank()) {
            storage.writeText(CORE_FACTS_FILE, "[]", mimeType = "application/json")
        }
        if (storage.readText(COMPRESSED_HISTORY_FILE).isNullOrBlank()) {
            storage.writeText(COMPRESSED_HISTORY_FILE, DEFAULT_HISTORY_HEADER, mimeType = "text/plain")
        }
        refreshSnapshot()
        runCatching {
            Log.i(
                TAG,
                "SparkMemory ready at ${storage.folderDisplayPath} (mirror=${storage.mirrorDisplayPath}, facts=${_uiSnapshot.value.facts.size}, sessions=${_uiSnapshot.value.sessionCount})"
            )
        }
    }

    /**
     * Begins either a Normal session (`freshStart = false`) or Single-Session Fresh Start (`freshStart = true`).
     * Returns the compact memory context string ready to embed into Spark's Gemini Live `systemInstruction`.
     */
    fun startSession(freshStart: Boolean = false): String {
        synchronized(stateLock) {
            isFreshStartSession = freshStart
            uncompactedTranscript.setLength(0)
            activeSessionFile = if (freshStart) {
                null
            } else {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMsProvider()))
                "$SESSIONS_DIR/session_${stamp}.jsonl"
            }
        }
        refreshSnapshot()
        val memoryContext = buildSystemInstructionMemoryBlock(freshStart = freshStart)
        runCatching {
            Log.i(
                TAG,
                if (freshStart) {
                    "MEMORY: Started FRESH_START session (zero historical memory injected; permanent disk preserved)"
                } else {
                    "MEMORY: Started NORMAL session (facts=${_uiSnapshot.value.facts.size}, contextChars=${memoryContext.length})"
                }
            )
        }
        return memoryContext
    }

    /**
     * Records a transcript or key tool line incrementally during an active voice session.
     * In Fresh Start mode, conversation lines are kept isolated from disk history and compression.
     */
    fun recordTurn(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        var triggerThresholdCompression = false
        synchronized(stateLock) {
            if (isFreshStartSession) {
                // Keep Fresh Start conversation completely isolated from long-term files!
                return
            }
            val file = activeSessionFile ?: run {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMsProvider()))
                "$SESSIONS_DIR/session_${stamp}.jsonl".also { activeSessionFile = it }
            }
            val tsIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(nowMsProvider()))
            val jsonLine = JSONObject()
                .put("ts", tsIso)
                .put("role", role)
                .put("text", clean)
                .put("freshStart", false)
                .toString()
            storage.appendLine(file, jsonLine, mimeType = "text/plain")

            val label = if (role.equals("user", ignoreCase = true)) "USER" else "SPARK"
            uncompactedTranscript.append(label).append(": ").append(clean).append('\n')
            if (uncompactedTranscript.length >= UNCOMPACTED_CHAR_THRESHOLD) {
                triggerThresholdCompression = true
            }
        }

        if (triggerThresholdCompression) {
            scope.launch {
                compressPendingTranscriptsAsync(reason = "threshold_6000_chars")
            }
        }
    }

    /**
     * Persists a durable fact directly to `core_facts.json` (even during Fresh Start if requested explicitly).
     */
    fun rememberFact(category: String, fact: String): MemoryFact? {
        val cleanFact = fact.trim()
        if (cleanFact.isEmpty()) return null
        val cleanCat = category.trim().ifBlank { "GENERAL" }.uppercase(Locale.US)
        val now = nowMsProvider()

        val saved: MemoryFact
        synchronized(stateLock) {
            val current = readCoreFacts().toMutableList()
            val normalizedNew = normalizeForDedup(cleanFact)
            val existingIdx = current.indexOfFirst { existing ->
                val normOld = normalizeForDedup(existing.fact)
                normOld == normalizedNew ||
                    (normalizedNew.length >= 12 && normOld.contains(normalizedNew)) ||
                    (normOld.length >= 12 && normalizedNew.contains(normOld))
            }
            if (existingIdx >= 0) {
                val old = current[existingIdx]
                saved = old.copy(
                    category = cleanCat,
                    fact = if (cleanFact.length >= old.fact.length) cleanFact else old.fact,
                    updatedAtMs = now
                )
                current[existingIdx] = saved
            } else {
                saved = MemoryFact(
                    id = UUID.randomUUID().toString(),
                    category = cleanCat,
                    fact = cleanFact,
                    createdAtMs = now,
                    updatedAtMs = now
                )
                current.add(saved)
            }
            writeCoreFacts(current)
        }
        refreshSnapshot()
        runCatching { Log.i(TAG, "Saved memory fact [$cleanCat]: $cleanFact") }
        return saved
    }

    fun deleteFact(factId: String): Boolean {
        val removed: Boolean
        synchronized(stateLock) {
            val current = readCoreFacts()
            val filtered = current.filterNot { it.id == factId }
            removed = filtered.size != current.size
            if (removed) {
                writeCoreFacts(filtered)
            }
        }
        if (removed) refreshSnapshot()
        return removed
    }

    fun searchMemory(query: String): MemorySearchResult {
        val cleanQuery = query.trim()
        val tokens = cleanQuery.lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }

        fun matches(candidate: String): Boolean {
            if (tokens.isEmpty()) return true
            val lower = candidate.lowercase(Locale.US)
            return tokens.any { lower.contains(it) }
        }

        val facts = readCoreFacts().filter { f -> matches("${f.category} ${f.fact}") }
        val history = readCompressedHistory()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("# Spark Memory History") && matches(it) }
            .takeLast(8)

        val sessionExcerpts = ArrayList<String>()
        val recentSessions = storage.listFiles(SESSIONS_DIR).takeLast(5).reversed()
        for (sessionPath in recentSessions) {
            val content = storage.readText(sessionPath) ?: continue
            for (line in content.lines().reversed()) {
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val role = obj.optString("role", "user")
                val text = obj.optString("text", "")
                if (text.isNotBlank() && matches(text)) {
                    sessionExcerpts.add("${role.uppercase(Locale.US)}: ${text.take(140)}")
                    if (sessionExcerpts.size >= 8) break
                }
            }
            if (sessionExcerpts.size >= 8) break
        }

        return MemorySearchResult(
            query = cleanQuery,
            matchingFacts = facts,
            historyExcerpts = history,
            sessionExcerpts = sessionExcerpts
        )
    }

    /**
     * Ends current session cleanly:
     * - If Fresh Start, leaves disk untouched and clears Fresh Start isolation flag.
     * - If Normal and uncompacted buffer is non-empty, triggers background compression.
     */
    fun endSession() {
        val wasFresh = synchronized(stateLock) {
            val prev = isFreshStartSession
            isFreshStartSession = false
            activeSessionFile = null
            prev
        }
        refreshSnapshot()
        if (!wasFresh && synchronized(stateLock) { uncompactedTranscript.isNotBlank() }) {
            scope.launch {
                compressPendingTranscriptsAsync(reason = "session_end")
            }
        }
    }

    /**
     * Compresses pending uncompacted transcript synchronously (callable from Settings button or unit tests).
     */
    suspend fun compressPendingTranscriptsAsync(reason: String = "manual"): MemoryCompressionOutput? {
        return compressMutex.withLock {
            val transcriptSnapshot: String
            synchronized(stateLock) {
                transcriptSnapshot = uncompactedTranscript.toString().trim()
                if (transcriptSnapshot.isEmpty()) {
                    // Nothing pending in RAM; check latest session file if manual trigger
                    if (reason != "manual") return@withLock null
                }
                uncompactedTranscript.setLength(0)
            }

            val effectiveTranscript = transcriptSnapshot.ifBlank {
                readLatestSessionDigestForManualCompaction()
            }
            if (effectiveTranscript.isBlank()) {
                refreshSnapshot(lastNote = "Nothing new to compress")
                return@withLock null
            }

            _uiSnapshot.value = _uiSnapshot.value.copy(isCompressing = true)
            val existingFacts = synchronized(stateLock) { readCoreFacts() }
            val existingHistory = synchronized(stateLock) { readCompressedHistory() }
            val now = nowMsProvider()

            val output = try {
                SparkMemoryCompressor.compress(
                    client = summarizationClient,
                    apiKey = apiKeyProvider(),
                    existingFacts = existingFacts,
                    existingHistoryMarkdown = existingHistory,
                    rawTranscript = effectiveTranscript,
                    nowMs = now
                )
            } catch (t: Throwable) {
                runCatching { Log.e(TAG, "Memory compression failed: ${t.message}", t) }
                _uiSnapshot.value = _uiSnapshot.value.copy(isCompressing = false)
                return@withLock null
            }

            for ((cat, factText) in output.extractedFacts) {
                rememberFact(cat, factText)
            }
            synchronized(stateLock) {
                storage.writeText(COMPRESSED_HISTORY_FILE, output.rolledHistoryMarkdown, mimeType = "text/plain")
            }
            refreshSnapshot(lastNote = "Compressed ($reason): ${output.extractedFacts.size} new fact(s)")
            runCatching {
                Log.i(TAG, "Memory compression finished ($reason): factsAdded=${output.extractedFacts.size}, historyChars=${output.rolledHistoryMarkdown.length}")
            }
            output
        }
    }

    /**
     * Builds the bounded long-term memory block injected into `systemInstruction`.
     * Returns `""` when `freshStart == true`.
     */
    fun buildSystemInstructionMemoryBlock(freshStart: Boolean = isFreshStartSession): String {
        if (freshStart) return ""

        val facts = readCoreFacts()
        val history = readCompressedHistory()
        val latestDigest = readLatestSessionDigestLineSummary()

        if (facts.isEmpty() && history.removePrefix("# Spark Memory History").isBlank() && latestDigest.isBlank()) {
            return ""
        }

        val sb = StringBuilder()
        sb.append("[LONG_TERM_MEMORY — Remember seamlessly as natural background knowledge; do not recite robotically.]\n")
        if (facts.isNotEmpty()) {
            sb.append("Core Facts About User:\n")
            val factsBudget = 2_400
            var written = 0
            for (f in facts.takeLast(45)) {
                val line = "- [${f.category}] ${f.fact}\n"
                if (written + line.length > factsBudget) break
                sb.append(line)
                written += line.length
            }
        }
        val cleanedHistory = history.removePrefix("# Spark Memory History").trim()
        if (cleanedHistory.isNotEmpty()) {
            sb.append("\nCompressed History Summary:\n")
            val remainingForHistory = (MAX_PROMPT_MEMORY_CHARS - sb.length - 800).coerceAtLeast(600)
            sb.append(cleanedHistory.takeLast(remainingForHistory)).append('\n')
        }
        if (latestDigest.isNotBlank() && sb.length + latestDigest.length < MAX_PROMPT_MEMORY_CHARS) {
            sb.append("\nMost Recent Session Snippets:\n").append(latestDigest)
        }
        return sb.toString().take(MAX_PROMPT_MEMORY_CHARS)
    }

    private fun readCoreFacts(): List<MemoryFact> {
        val raw = storage.readText(CORE_FACTS_FILE) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = ArrayList<MemoryFact>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val fact = obj.optString("fact", "").trim()
            if (fact.isEmpty()) continue
            list.add(
                MemoryFact(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    category = obj.optString("category", "GENERAL"),
                    fact = fact,
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L)
                )
            )
        }
        return list
    }

    private fun writeCoreFacts(facts: List<MemoryFact>) {
        val arr = JSONArray()
        for (f in facts) {
            arr.put(
                JSONObject()
                    .put("id", f.id)
                    .put("category", f.category)
                    .put("fact", f.fact)
                    .put("createdAtMs", f.createdAtMs)
                    .put("updatedAtMs", f.updatedAtMs)
            )
        }
        storage.writeText(CORE_FACTS_FILE, arr.toString(2), mimeType = "application/json")
    }

    private fun readCompressedHistory(): String {
        return storage.readText(COMPRESSED_HISTORY_FILE)?.trim().orEmpty()
    }

    private fun readLatestSessionDigestForManualCompaction(): String {
        val latest = storage.listFiles(SESSIONS_DIR).lastOrNull() ?: return ""
        val raw = storage.readText(latest) ?: return ""
        return raw.lines().mapNotNull { line ->
            val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
            val role = obj.optString("role", "user").uppercase(Locale.US)
            val text = obj.optString("text", "")
            if (text.isBlank()) null else "$role: $text"
        }.joinToString("\n")
    }

    private fun readLatestSessionDigestLineSummary(): String {
        val sessions = storage.listFiles(SESSIONS_DIR)
        val latest = sessions.lastOrNull { it != activeSessionFile } ?: return ""
        val raw = storage.readText(latest) ?: return ""
        return raw.lines().takeLast(6).mapNotNull { line ->
            val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
            val role = obj.optString("role", "user").uppercase(Locale.US)
            val text = obj.optString("text", "").take(120)
            if (text.isBlank()) null else "- $role: $text"
        }.joinToString("\n")
    }

    fun refreshSnapshot(lastNote: String? = null) {
        val facts = synchronized(stateLock) { readCoreFacts() }
        val history = synchronized(stateLock) { readCompressedHistory() }
        val sessionsCount = storage.listFiles(SESSIONS_DIR).size
        val prev = _uiSnapshot.value
        _uiSnapshot.value = SparkMemoryUiSnapshot(
            folderPathLabel = storage.folderDisplayPath,
            mirrorPathLabel = storage.mirrorDisplayPath,
            facts = facts,
            compressedHistoryMarkdown = history,
            sessionCount = sessionsCount,
            isFreshStartActive = isFreshStartSession,
            isCompressing = false,
            lastCompressionNote = lastNote ?: prev.lastCompressionNote
        )
    }

    private fun normalizeForDedup(input: String): String {
        return input.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "SparkMemory"
        const val CORE_FACTS_FILE = "core_facts.json"
        const val COMPRESSED_HISTORY_FILE = "compressed_history.md"
        const val SESSIONS_DIR = "sessions"
        const val UNCOMPACTED_CHAR_THRESHOLD = 6_000
        const val MAX_PROMPT_MEMORY_CHARS = 7_500
        private const val DEFAULT_HISTORY_HEADER = "# Spark Memory History\n"
    }
}
