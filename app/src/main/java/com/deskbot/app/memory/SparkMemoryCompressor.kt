package com.deskbot.app.memory

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Async memory summarization contract allowing clean REST compression (`gemini-3.5-flash-lite` ->
 * `gemini-3.8-flash` fallback) plus deterministic offline extractive summarization.
 */
interface MemorySummarizationClient {
    suspend fun compress(
        apiKey: String,
        existingFacts: List<MemoryFact>,
        existingHistoryMarkdown: String,
        rawTranscript: String,
        dateLabel: String
    ): Result<MemoryCompressionOutput>
}

class GeminiMemorySummarizationClient(
    private val modelsToTry: List<String> = listOf(PRIMARY_MODEL, FALLBACK_MODEL)
) : MemorySummarizationClient {

    override suspend fun compress(
        apiKey: String,
        existingFacts: List<MemoryFact>,
        existingHistoryMarkdown: String,
        rawTranscript: String,
        dateLabel: String
    ): Result<MemoryCompressionOutput> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Missing Gemini API key"))
        }

        val promptText = buildCompressionPrompt(
            existingFacts = existingFacts,
            existingHistoryMarkdown = existingHistoryMarkdown,
            rawTranscript = rawTranscript,
            dateLabel = dateLabel
        )

        var lastError: Throwable? = null
        for (model in modelsToTry) {
            val attempt = callGenerateContentJson(key, model, promptText)
            if (attempt.isSuccess) {
                runCatching { Log.i(TAG, "Memory compressed cleanly with $model") }
                return@withContext attempt
            } else {
                lastError = attempt.exceptionOrNull()
                runCatching { Log.w(TAG, "Compression model $model failed: ${lastError?.message}") }
            }
        }
        Result.failure(lastError ?: IllegalStateException("All Gemini compression models failed"))
    }

    private fun callGenerateContentJson(
        apiKey: String,
        modelName: String,
        promptText: String
    ): Result<MemoryCompressionOutput> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.2)
                )
                .toString()

            conn.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP $code from $modelName: ${body.take(180)}"))
            }

            val jsonText = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            Result.success(parseCompressionJson(jsonText))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        private const val TAG = "SparkMemory"
        const val PRIMARY_MODEL = "gemini-3.5-flash-lite"
        const val FALLBACK_MODEL = "gemini-3.8-flash"
        private const val TIMEOUT_MS = 12_000

        internal fun buildCompressionPrompt(
            existingFacts: List<MemoryFact>,
            existingHistoryMarkdown: String,
            rawTranscript: String,
            dateLabel: String
        ): String {
            val factsList = existingFacts.joinToString("\n") { "- [${it.category}] ${it.fact}" }
                .ifBlank { "(none yet)" }
            return """
                Compress Spark companion conversation transcripts into durable facts and a tight chronological summary.
                Return strictly valid JSON matching:
                {
                  "new_facts": [{"category": "PREFERENCE|PROJECT|PEOPLE|ROUTINE|JOKE|GENERAL", "fact": "concise third-person or user fact"}],
                  "session_summary": "1-3 dense sentences summarizing this session for date $dateLabel",
                  "rolled_history_markdown": "updated chronological markdown combining earlier history plus this session in <= 3500 chars"
                }

                EXISTING CORE FACTS (do NOT repeat duplicates):
                $factsList

                PRIOR COMPRESSED HISTORY:
                ${existingHistoryMarkdown.take(3_500)}

                NEW RAW SESSION TRANSCRIPT:
                ${rawTranscript.take(9_000)}
            """.trimIndent()
        }

        internal fun parseCompressionJson(rawJson: String): MemoryCompressionOutput {
            val cleaned = rawJson.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val root = JSONObject(cleaned)
            val factsArr = root.optJSONArray("new_facts") ?: JSONArray()
            val facts = ArrayList<Pair<String, String>>(factsArr.length())
            for (i in 0 until factsArr.length()) {
                val obj = factsArr.optJSONObject(i) ?: continue
                val cat = obj.optString("category", "GENERAL").trim().ifBlank { "GENERAL" }.uppercase(Locale.US)
                val fact = obj.optString("fact", "").trim()
                if (fact.isNotEmpty()) {
                    facts.add(cat to fact)
                }
            }
            val summary = root.optString("session_summary", "").trim()
            val rolled = root.optString("rolled_history_markdown", "").trim()
            return MemoryCompressionOutput(
                extractedFacts = facts,
                sessionSummary = summary,
                rolledHistoryMarkdown = rolled
            )
        }
    }
}

/**
 * Orchestrates Gemini compression with clean deterministic offline extractive fallback
 * so transcripts are never lost when API key is missing or offline.
 */
object SparkMemoryCompressor {
    const val MAX_HISTORY_CHARS = 4_200

    suspend fun compress(
        client: MemorySummarizationClient,
        apiKey: String,
        existingFacts: List<MemoryFact>,
        existingHistoryMarkdown: String,
        rawTranscript: String,
        nowMs: Long = System.currentTimeMillis()
    ): MemoryCompressionOutput {
        val dateLabel = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(nowMs))
        val remote = runCatching {
            client.compress(
                apiKey = apiKey,
                existingFacts = existingFacts,
                existingHistoryMarkdown = existingHistoryMarkdown,
                rawTranscript = rawTranscript,
                dateLabel = dateLabel
            )
        }.getOrNull()

        val result = remote?.getOrNull()
        if (result != null && result.sessionSummary.isNotBlank()) {
            val mergedHistory = if (result.rolledHistoryMarkdown.isNotBlank()) {
                boundHistoryMarkdown(result.rolledHistoryMarkdown)
            } else {
                appendSectionToHistory(existingHistoryMarkdown, dateLabel, result.sessionSummary)
            }
            return result.copy(rolledHistoryMarkdown = mergedHistory)
        }

        return extractiveFallback(
            existingHistoryMarkdown = existingHistoryMarkdown,
            rawTranscript = rawTranscript,
            dateLabel = dateLabel
        )
    }

    fun extractiveFallback(
        existingHistoryMarkdown: String,
        rawTranscript: String,
        dateLabel: String
    ): MemoryCompressionOutput {
        val lines = rawTranscript.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val extractedFacts = ArrayList<Pair<String, String>>()
        val factTriggers = listOf(
            Regex("\\b(my name is|call me)\\b") to "PEOPLE",
            Regex("\\b(my favorite|i\\s+(really\\s+|always\\s+)?(like|love|prefer|enjoy))\\b") to "PREFERENCE",
            Regex("\\b(i am working on|working on)\\b") to "PROJECT",
            Regex("\\bremember that\\b") to "GENERAL",
            Regex("\\b(every day i|my routine)\\b") to "ROUTINE"
        )

        val userSnippets = ArrayList<String>()
        val assistantSnippets = ArrayList<String>()

        for (line in lines) {
            val lower = line.lowercase(Locale.US)
            val isUser = lower.startsWith("user:") || lower.startsWith("[user]")
            val content = line.substringAfter(":", line).trim()
            if (isUser) {
                if (content.length >= 6) userSnippets.add(content.take(140))
                val lowerContent = content.lowercase(Locale.US)
                for ((pattern, cat) in factTriggers) {
                    if (pattern.containsMatchIn(lowerContent) && content.length in 10..180) {
                        extractedFacts.add(cat to content)
                        break
                    }
                }
            } else if (!lower.startsWith("[system") && content.length >= 8) {
                assistantSnippets.add(content.take(120))
            }
        }

        val summary = buildString {
            if (userSnippets.isNotEmpty()) {
                append("User discussed: ")
                append(userSnippets.takeLast(4).joinToString(" | "))
            }
            if (assistantSnippets.isNotEmpty()) {
                if (isNotEmpty()) append(". ")
                append("Spark replied: ")
                append(assistantSnippets.takeLast(2).joinToString(" | "))
            }
            if (isEmpty() && lines.isNotEmpty()) {
                append(lines.takeLast(3).joinToString(" | ").take(240))
            }
        }.ifBlank { "Brief offline voice exchange." }

        val updatedHistory = appendSectionToHistory(existingHistoryMarkdown, dateLabel, summary)
        return MemoryCompressionOutput(
            extractedFacts = extractedFacts.distinctBy { it.second.lowercase(Locale.US) },
            sessionSummary = summary,
            rolledHistoryMarkdown = updatedHistory
        )
    }

    internal fun appendSectionToHistory(
        existingHistoryMarkdown: String,
        dateLabel: String,
        summary: String
    ): String {
        val cleanHeader = if (existingHistoryMarkdown.isBlank()) {
            "# Spark Memory History\n"
        } else {
            existingHistoryMarkdown.trimEnd() + "\n"
        }
        val combined = "$cleanHeader\n## $dateLabel\n- $summary\n"
        return boundHistoryMarkdown(combined)
    }

    internal fun boundHistoryMarkdown(markdown: String): String {
        if (markdown.length <= MAX_HISTORY_CHARS) return markdown
        val header = "# Spark Memory History\n"
        val body = markdown.removePrefix("# Spark Memory History").trim()
        val keptTail = body.takeLast((MAX_HISTORY_CHARS - header.length - 40).coerceAtLeast(400))
        val firstBreak = keptTail.indexOf("\n## ").let { if (it > 0) it else 0 }
        return "$header\n*(Older entries trimmed)*\n${keptTail.substring(firstBreak).trimStart()}\n"
    }
}
