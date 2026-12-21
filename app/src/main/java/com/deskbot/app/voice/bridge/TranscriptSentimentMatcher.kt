package com.deskbot.app.voice.bridge

import com.deskbot.app.avatar.engine.AvatarFaceExpression

/**
 * Lightweight zero-latency backup classifier inspecting spoken `outputAudioTranscription` chunks
 * ONLY when Gemini has not explicitly called `set_bot_emotion` in the last 3 seconds.
 */
object TranscriptSentimentMatcher {
    private val LAUGH_REGEX = Regex("\\b(haha|hehe|lol|lmao|hilarious|joking)\\b", RegexOption.IGNORE_CASE)
    private val SURPRISE_REGEX = Regex("\\b(whoa|wait what|no way|oh my|what on earth)\\b", RegexOption.IGNORE_CASE)
    private val EMPATHY_REGEX = Regex("\\b(aww+|sorry to hear|here for you|that sounds tough|hang in there)\\b", RegexOption.IGNORE_CASE)
    private val CURIOUS_REGEX = Regex("\\b(hmm+|interesting|wonder why|curious|wait a sec)\\b", RegexOption.IGNORE_CASE)
    private val EXCITED_REGEX = Regex("\\b(nice!|awesome|amazing|woohoo|incredible|nailed it)\\b", RegexOption.IGNORE_CASE)

    fun match(transcriptChunk: String): AvatarFaceExpression? {
        val text = transcriptChunk.trim()
        if (text.isEmpty()) return null
        return when {
            SURPRISE_REGEX.containsMatchIn(text) -> AvatarFaceExpression.SURPRISED
            EXCITED_REGEX.containsMatchIn(text) || text.contains("!") && text.contains("nice", ignoreCase = true) ->
                AvatarFaceExpression.STARSTRUCK
            LAUGH_REGEX.containsMatchIn(text) -> AvatarFaceExpression.PLAYFUL
            EMPATHY_REGEX.containsMatchIn(text) -> AvatarFaceExpression.EMPATHETIC
            CURIOUS_REGEX.containsMatchIn(text) -> AvatarFaceExpression.CURIOUS
            else -> null
        }
    }
}
