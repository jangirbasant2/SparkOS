package com.deskbot.app.vision.recognition

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Local persistence and similarity matcher for enrolled face profiles.
 */
interface FaceProfileRepository {
    val profiles: StateFlow<List<FaceProfile>>

    fun enrollProfile(name: String, embeddings: List<FloatArray>): FaceProfile
    fun deleteProfile(id: String)
    fun clearAll()
    fun match(descriptor: FloatArray): RecognizedFace
}

/**
 * Pure matching helper shared by [JsonFaceProfileRepository] and JVM unit tests.
 */
object FaceProfileMatcher {
    fun match(descriptor: FloatArray, profiles: List<FaceProfile>): RecognizedFace {
        if (profiles.isEmpty()) {
            return RecognizedFace(name = null, confidence = 0f, isKnown = false)
        }

        var bestName: String? = null
        var bestScore = 0f

        for (profile in profiles) {
            if (profile.embeddings.isEmpty()) continue
            var maxSampleScore = 0f
            var sumScore = 0f
            for (emb in profile.embeddings) {
                val score = FaceDescriptorExtractor.similarity(descriptor, emb)
                if (score > maxSampleScore) maxSampleScore = score
                sumScore += score
            }
            val avgScore = sumScore / profile.embeddings.size.toFloat()
            val combined = maxSampleScore * 0.6f + avgScore * 0.4f
            if (combined > bestScore) {
                bestScore = combined
                bestName = profile.name
            }
        }

        val known = bestName != null && bestScore >= FaceDescriptorExtractor.MATCH_THRESHOLD
        return RecognizedFace(
            name = if (known) bestName else null,
            confidence = bestScore,
            isKnown = known
        )
    }
}

class JsonFaceProfileRepository(context: Context) : FaceProfileRepository {

    private val storageFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    private val _profiles = MutableStateFlow(loadFromDisk())
    override val profiles: StateFlow<List<FaceProfile>> = _profiles.asStateFlow()

    override fun enrollProfile(name: String, embeddings: List<FloatArray>): FaceProfile {
        val cleanName = name.trim().ifEmpty { "User" }
        val profile = FaceProfile(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            embeddings = embeddings,
            createdAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            val updated = _profiles.value.filterNot { it.name.equals(cleanName, ignoreCase = true) } + profile
            _profiles.value = updated
            saveToDisk(updated)
        }
        return profile
    }

    override fun deleteProfile(id: String) {
        synchronized(lock) {
            val updated = _profiles.value.filterNot { it.id == id }
            _profiles.value = updated
            saveToDisk(updated)
        }
    }

    override fun clearAll() {
        synchronized(lock) {
            _profiles.value = emptyList()
            saveToDisk(emptyList())
        }
    }

    override fun match(descriptor: FloatArray): RecognizedFace {
        return FaceProfileMatcher.match(descriptor, _profiles.value)
    }

    private fun loadFromDisk(): List<FaceProfile> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val embArr = obj.getJSONArray("embeddings")
                    val embeddings = buildList(embArr.length()) {
                        for (j in 0 until embArr.length()) {
                            val vecArr = embArr.getJSONArray(j)
                            val vec = FloatArray(vecArr.length()) { k -> vecArr.getDouble(k).toFloat() }
                            if (vec.size == FaceDescriptorExtractor.DESCRIPTOR_SIZE) add(vec)
                        }
                    }
                    if (embeddings.isNotEmpty()) {
                        add(
                            FaceProfile(
                                id = obj.getString("id"),
                                name = obj.getString("name"),
                                embeddings = embeddings,
                                createdAtMs = obj.optLong("createdAtMs", 0L)
                            )
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed loading face profiles", t)
            emptyList()
        }
    }

    private fun saveToDisk(profiles: List<FaceProfile>) {
        try {
            val arr = JSONArray()
            for (p in profiles) {
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("createdAtMs", p.createdAtMs)
                    val embArr = JSONArray()
                    for (emb in p.embeddings) {
                        val vecArr = JSONArray()
                        for (v in emb) vecArr.put(v.toDouble())
                        embArr.put(vecArr)
                    }
                    put("embeddings", embArr)
                }
                arr.put(obj)
            }
            storageFile.writeText(arr.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving face profiles", t)
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val FILE_NAME = "deskbot_face_profiles.json"
    }
}
