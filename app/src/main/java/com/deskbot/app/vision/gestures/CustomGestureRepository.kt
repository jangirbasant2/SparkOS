package com.deskbot.app.vision.gestures

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.sqrt

/**
 * Persistence store for user-taught custom gestures (ready for Phase 4 voice naming).
 */
interface CustomGestureRepository {
    val gestures: StateFlow<List<CustomGesture>>

    fun saveGesture(name: String, signature: GestureFeatureVector): CustomGesture
    fun renameGesture(id: String, newName: String)
    fun deleteGesture(id: String)
    fun match(signature: GestureFeatureVector): GestureMatch?
}

object CustomGestureMatcher {
    const val MATCH_SIMILARITY_THRESHOLD = 0.89f

    fun match(signature: GestureFeatureVector, saved: List<CustomGesture>): GestureMatch? {
        if (saved.isEmpty() || signature.values.isEmpty()) return null

        var bestName: String? = null
        var bestSim = 0f

        for (gesture in saved) {
            if (gesture.handCount != signature.handCount) continue
            if (gesture.featureVector.size != signature.values.size) continue
            val sim = cosineSimilarity(signature.values, gesture.featureVector)
            if (sim > bestSim) {
                bestSim = sim
                bestName = gesture.name
            }
        }

        return if (bestName != null && bestSim >= MATCH_SIMILARITY_THRESHOLD) {
            GestureMatch(
                label = bestName.uppercase(),
                confidence = bestSim,
                isCustom = true,
                isTwoHand = signature.handCount == 2
            )
        } else {
            null
        }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-5f) (dot / denom).coerceIn(-1f, 1f) else 0f
    }
}

class JsonCustomGestureRepository(context: Context) : CustomGestureRepository {

    private val storageFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()

    private val _gestures = MutableStateFlow(loadFromDisk())
    override val gestures: StateFlow<List<CustomGesture>> = _gestures.asStateFlow()

    override fun saveGesture(name: String, signature: GestureFeatureVector): CustomGesture {
        val cleanName = name.trim().ifEmpty { "CUSTOM" }.uppercase()
        val gesture = CustomGesture(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            handCount = signature.handCount,
            featureVector = signature.values.copyOf(),
            createdAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            val updated = _gestures.value.filterNot {
                it.name.equals(cleanName, ignoreCase = true) && it.handCount == signature.handCount
            } + gesture
            _gestures.value = updated
            saveToDisk(updated)
        }
        return gesture
    }

    override fun renameGesture(id: String, newName: String) {
        val cleanName = newName.trim().ifEmpty { return }.uppercase()
        synchronized(lock) {
            val updated = _gestures.value.map {
                if (it.id == id) it.copy(name = cleanName) else it
            }
            _gestures.value = updated
            saveToDisk(updated)
        }
    }

    override fun deleteGesture(id: String) {
        synchronized(lock) {
            val updated = _gestures.value.filterNot { it.id == id }
            _gestures.value = updated
            saveToDisk(updated)
        }
    }

    override fun match(signature: GestureFeatureVector): GestureMatch? {
        return CustomGestureMatcher.match(signature, _gestures.value)
    }

    private fun loadFromDisk(): List<CustomGesture> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val vecArr = obj.getJSONArray("featureVector")
                    val vec = FloatArray(vecArr.length()) { k -> vecArr.getDouble(k).toFloat() }
                    if (vec.isNotEmpty()) {
                        add(
                            CustomGesture(
                                id = obj.getString("id"),
                                name = obj.getString("name"),
                                handCount = obj.getInt("handCount"),
                                featureVector = vec,
                                createdAtMs = obj.optLong("createdAtMs", 0L)
                            )
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed loading custom gestures", t)
            emptyList()
        }
    }

    private fun saveToDisk(gestures: List<CustomGesture>) {
        try {
            val arr = JSONArray()
            for (g in gestures) {
                val obj = JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("handCount", g.handCount)
                    put("createdAtMs", g.createdAtMs)
                    val vecArr = JSONArray()
                    for (v in g.featureVector) vecArr.put(v.toDouble())
                    put("featureVector", vecArr)
                }
                arr.put(obj)
            }
            storageFile.writeText(arr.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving custom gestures", t)
        }
    }

    companion object {
        private const val TAG = "DeskBotVision"
        private const val FILE_NAME = "deskbot_custom_gestures.json"
    }
}
