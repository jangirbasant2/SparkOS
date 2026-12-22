package com.deskbot.app.vision.recognition

/**
 * Persisted local face identity profile enrolled from 5 front-facing descriptor samples.
 */
data class FaceProfile(
    val id: String,
    val name: String,
    val embeddings: List<FloatArray>,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Live face recognition decision attached to the tracked target.
 */
data class RecognizedFace(
    val name: String? = null,
    val confidence: Float = 0f,
    val isKnown: Boolean = false
) {
    val isOwnerBasant: Boolean
        get() = isKnown && name.equals("Basant", ignoreCase = true)

    val displayLabel: String
        get() = when {
            isKnown && !name.isNullOrBlank() -> name.uppercase()
            !name.isNullOrBlank() -> name.uppercase()
            else -> "GUEST"
        }
}

/**
 * Live progress snapshot during 5-sample (~3s) face enrollment.
 */
data class FaceEnrollmentState(
    val isActive: Boolean = false,
    val targetName: String = "",
    val capturedSamples: Int = 0,
    val requiredSamples: Int = 5,
    val statusHint: String = ""
)
