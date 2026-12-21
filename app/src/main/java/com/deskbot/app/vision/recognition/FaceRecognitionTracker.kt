package com.deskbot.app.vision.recognition

import com.deskbot.app.vision.TrackingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Temporal majority-vote recognizer (500ms window) + 5-sample enrollment session manager.
 */
class FaceRecognitionTracker(
    private val repository: FaceProfileRepository,
    private val voteWindowMs: Long = VOTE_WINDOW_MS
) {
    private data class VoteSample(
        val timestampMs: Long,
        val match: RecognizedFace
    )

    private val voteHistory = ArrayDeque<VoteSample>()
    private val lock = Any()

    // Enrollment state
    private val _enrollmentState = MutableStateFlow(FaceEnrollmentState())
    val enrollmentState: StateFlow<FaceEnrollmentState> = _enrollmentState.asStateFlow()
    private val collectedSamples = ArrayList<FloatArray>(REQUIRED_SAMPLES)
    private var lastSampleTimeMs = 0L

    fun startEnrollment(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            collectedSamples.clear()
            lastSampleTimeMs = 0L
            _enrollmentState.value = FaceEnrollmentState(
                isActive = true,
                targetName = trimmed,
                capturedSamples = 0,
                requiredSamples = REQUIRED_SAMPLES,
                statusHint = "Look straight at camera..."
            )
        }
    }

    fun cancelEnrollment() {
        synchronized(lock) {
            collectedSamples.clear()
            _enrollmentState.value = FaceEnrollmentState(isActive = false)
        }
    }

    fun update(
        mode: TrackingMode,
        extraction: FaceDescriptorExtractor.ExtractionResult?,
        nowMs: Long
    ): RecognizedFace {
        if (mode == TrackingMode.FULL_ROOM) {
            synchronized(lock) {
                voteHistory.clear()
            }
            return RecognizedFace(name = "TRACKING", confidence = 0f, isKnown = false)
        }

        if (mode == TrackingMode.SEARCHING || extraction == null) {
            return majorityVoteOrGuest(nowMs)
        }

        synchronized(lock) {
            // Handle active enrollment capture (~5 samples over ~3 seconds)
            val currentEnroll = _enrollmentState.value
            if (currentEnroll.isActive) {
                if (!extraction.isFrontFacing) {
                    _enrollmentState.value = currentEnroll.copy(
                        statusHint = "Face camera straight-on"
                    )
                } else if (nowMs - lastSampleTimeMs >= ENROLL_SAMPLE_INTERVAL_MS) {
                    lastSampleTimeMs = nowMs
                    collectedSamples.add(extraction.descriptor)
                    val count = collectedSamples.size
                    if (count >= REQUIRED_SAMPLES) {
                        val name = currentEnroll.targetName
                        val samplesCopy = collectedSamples.toList()
                        collectedSamples.clear()
                        repository.enrollProfile(name, samplesCopy)
                        _enrollmentState.value = FaceEnrollmentState(
                            isActive = false,
                            targetName = name,
                            capturedSamples = REQUIRED_SAMPLES,
                            requiredSamples = REQUIRED_SAMPLES,
                            statusHint = "Enrolled $name"
                        )
                    } else {
                        _enrollmentState.value = currentEnroll.copy(
                            capturedSamples = count,
                            statusHint = "Hold steady ($count/$REQUIRED_SAMPLES)"
                        )
                    }
                }
            }

            if (extraction.isFrontFacing) {
                val rawMatch = repository.match(extraction.descriptor)
                voteHistory.addLast(VoteSample(nowMs, rawMatch))
            }
        }

        return majorityVoteOrGuest(nowMs)
    }

    fun resetVotes() {
        synchronized(lock) {
            voteHistory.clear()
        }
    }

    private fun majorityVoteOrGuest(nowMs: Long): RecognizedFace {
        synchronized(lock) {
            val cutoff = nowMs - voteWindowMs
            while (voteHistory.isNotEmpty() && voteHistory.first().timestampMs < cutoff) {
                voteHistory.removeFirst()
            }
            if (voteHistory.isEmpty()) {
                return RecognizedFace(name = null, confidence = 0f, isKnown = false)
            }

            val counts = HashMap<String, Int>()
            val confidenceSums = HashMap<String, Float>()
            var unknownCount = 0

            for (sample in voteHistory) {
                val m = sample.match
                if (m.isKnown && m.name != null) {
                    counts[m.name] = (counts[m.name] ?: 0) + 1
                    confidenceSums[m.name] = (confidenceSums[m.name] ?: 0f) + m.confidence
                } else {
                    unknownCount++
                }
            }

            var bestName: String? = null
            var bestCount = 0
            for ((name, count) in counts) {
                if (count > bestCount) {
                    bestCount = count
                    bestName = name
                }
            }

            return if (bestName != null && bestCount >= unknownCount) {
                val avgConf = (confidenceSums[bestName] ?: 0f) / bestCount.toFloat()
                RecognizedFace(name = bestName, confidence = avgConf, isKnown = true)
            } else {
                RecognizedFace(name = null, confidence = 0f, isKnown = false)
            }
        }
    }

    companion object {
        const val VOTE_WINDOW_MS = 500L
        const val REQUIRED_SAMPLES = 5
        const val ENROLL_SAMPLE_INTERVAL_MS = 550L
    }
}
