package com.deskbot.app.avatar.draw

import android.os.SystemClock
import android.util.Log
import com.deskbot.app.core.config.AccentColorUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Natural Animated Screen Drawing & Erasing Engine (Phase 5.7).
 *
 * Parses stroke polylines AND convenient shape primitives (`circle`, `arc`, `line`) from JSON,
 * adds subtle organic hand-drawn jitter, defaults stroke colors strictly to Spark's active
 * accent color (unless overridden), and animates pen sketching stroke-by-stroke at 60 FPS.
 */
class SparkDrawingEngine {

    private val lock = Any()
    private val _state = MutableStateFlow(SparkDrawingState())
    val state: StateFlow<SparkDrawingState> = _state.asStateFlow()

    private var title: String = ""
    private var strokes: MutableList<DrawStroke> = mutableListOf()
    private var activeStrokeIdx: Int = 0
    private var activeStrokeProgress: Float = 1f
    private var activeStrokeStartMs: Long = 0L
    private var activeStrokeDurationMs: Long = 350L
    private var eraseAllStartMs: Long = -1L
    private var eraseAllProgress: Float = -1f

    fun drawFromJson(
        title: String,
        strokesJson: String,
        colorHex: String?,
        defaultAccentArgb: Long,
        clearPrevious: Boolean = true,
        nowMs: Long = SystemClock.uptimeMillis()
    ): Result<Int> {
        val resolvedColor = if (!colorHex.isNullOrBlank()) {
            AccentColorUtils.resolveFromHexOrAlias(colorHex)?.primaryArgb ?: defaultAccentArgb
        } else {
            defaultAccentArgb
        }

        val parsedStrokes = parseStrokesJson(strokesJson, resolvedColor)
        if (parsedStrokes.isEmpty()) {
            return Result.failure(IllegalArgumentException("No valid strokes could be parsed from strokes_json."))
        }

        synchronized(lock) {
            this.title = title.trim()
            eraseAllStartMs = -1L
            eraseAllProgress = -1f

            if (clearPrevious || strokes.isEmpty()) {
                strokes = parsedStrokes.toMutableList()
                activeStrokeIdx = 0
                activeStrokeProgress = 0f
                activeStrokeStartMs = nowMs
                activeStrokeDurationMs = strokeDurationFor(strokes[0])
            } else {
                val startIdx = strokes.size
                strokes.addAll(parsedStrokes)
                activeStrokeIdx = startIdx
                activeStrokeProgress = 0f
                activeStrokeStartMs = nowMs
                activeStrokeDurationMs = strokeDurationFor(strokes[startIdx])
            }
            publishLocked()
        }

        safeLog("Sketch '${title.trim()}' started (${parsedStrokes.size} strokes, clearPrev=$clearPrevious)")
        return Result.success(parsedStrokes.size)
    }

    fun erase(mode: EraseDrawingMode, nowMs: Long = SystemClock.uptimeMillis()): Int {
        val remainingCount: Int
        synchronized(lock) {
            if (strokes.isEmpty()) {
                eraseAllStartMs = -1L
                eraseAllProgress = -1f
                publishLocked()
                return 0
            }
            when (mode) {
                EraseDrawingMode.LAST_STROKE -> {
                    strokes.removeAt(strokes.lastIndex)
                    if (strokes.isEmpty()) {
                        title = ""
                        activeStrokeIdx = 0
                        activeStrokeProgress = 1f
                    } else {
                        activeStrokeIdx = activeStrokeIdx.coerceAtMost(strokes.lastIndex)
                        activeStrokeProgress = 1f
                    }
                    eraseAllStartMs = -1L
                    eraseAllProgress = -1f
                    remainingCount = strokes.size
                }
                EraseDrawingMode.ALL -> {
                    eraseAllStartMs = nowMs
                    eraseAllProgress = 0f
                    remainingCount = 0
                }
            }
            publishLocked()
        }
        safeLog("Erase drawing mode=${mode.name} (remaining=$remainingCount)")
        return remainingCount
    }

    fun clearImmediately() {
        synchronized(lock) {
            title = ""
            strokes.clear()
            activeStrokeIdx = 0
            activeStrokeProgress = 1f
            eraseAllStartMs = -1L
            eraseAllProgress = -1f
            publishLocked()
        }
    }

    fun stepFrame(nowMs: Long): SparkDrawingState {
        synchronized(lock) {
            if (strokes.isEmpty()) return _state.value

            if (eraseAllStartMs > 0L) {
                val elapsed = (nowMs - eraseAllStartMs).coerceAtLeast(0L)
                eraseAllProgress = (elapsed.toFloat() / ERASE_SWEEP_MS.toFloat()).coerceIn(0f, 1f)
                if (eraseAllProgress >= 1f) {
                    title = ""
                    strokes.clear()
                    activeStrokeIdx = 0
                    activeStrokeProgress = 1f
                    eraseAllStartMs = -1L
                    eraseAllProgress = -1f
                }
                publishLocked()
                return _state.value
            }

            if (activeStrokeIdx < strokes.size && activeStrokeProgress < 1f) {
                val elapsed = (nowMs - activeStrokeStartMs).coerceAtLeast(0L)
                val p = (elapsed.toFloat() / activeStrokeDurationMs.toFloat()).coerceIn(0f, 1f)
                if (p >= 1f) {
                    if (activeStrokeIdx < strokes.lastIndex) {
                        activeStrokeIdx++
                        activeStrokeProgress = 0f
                        activeStrokeStartMs = nowMs
                        activeStrokeDurationMs = strokeDurationFor(strokes[activeStrokeIdx])
                    } else {
                        activeStrokeProgress = 1f
                    }
                } else {
                    activeStrokeProgress = p
                }
                publishLocked()
            }
            return _state.value
        }
    }

    private fun publishLocked() {
        val penTip = if (eraseAllStartMs <= 0L && activeStrokeIdx in strokes.indices && activeStrokeProgress < 1f) {
            sampleStrokePointAt(strokes[activeStrokeIdx], activeStrokeProgress)
        } else {
            null
        }
        _state.value = SparkDrawingState(
            title = title,
            strokes = strokes.toList(),
            activeStrokeIndex = activeStrokeIdx,
            activeStrokeProgress = activeStrokeProgress,
            erasingAllProgress = eraseAllProgress,
            penTipNormalized = penTip
        )
    }

    private fun strokeDurationFor(stroke: DrawStroke): Long {
        var pathLen = 0f
        for (i in 1 until stroke.points.size) {
            pathLen += hypot(
                (stroke.points[i].x - stroke.points[i - 1].x).toDouble(),
                (stroke.points[i].y - stroke.points[i - 1].y).toDouble()
            ).toFloat()
        }
        return (260L + (pathLen * 520f).toLong()).coerceIn(240L, 680L)
    }

    private fun safeLog(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    companion object {
        private const val TAG = "SparkDraw"
        private const val ERASE_SWEEP_MS = 420L

        fun sampleStrokePointAt(stroke: DrawStroke, progress: Float): NormalizedDrawPoint? {
            if (stroke.points.isEmpty()) return null
            if (stroke.points.size == 1 || progress <= 0f) return stroke.points.first()
            if (progress >= 1f) return stroke.points.last()

            val effectivePts = if (stroke.closed && stroke.points.size >= 3) {
                stroke.points + stroke.points.first()
            } else {
                stroke.points
            }
            val fIdx = progress.coerceIn(0f, 1f) * (effectivePts.size - 1)
            val i0 = fIdx.toInt().coerceIn(0, effectivePts.size - 2)
            val frac = fIdx - i0
            val p0 = effectivePts[i0]
            val p1 = effectivePts[i0 + 1]
            return NormalizedDrawPoint(
                x = p0.x + (p1.x - p0.x) * frac,
                y = p0.y + (p1.y - p0.y) * frac
            )
        }

        /**
         * Parses JSON strokes array accepting BOTH raw vertex paths and shape helpers (`circle`, `arc`, `line`),
         * applying subtle organic hand-jitter so sketches feel naturally sketched.
         */
        fun parseStrokesJson(rawJson: String, defaultColorArgb: Long): List<DrawStroke> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return emptyList()

            val arr = runCatching {
                when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    trimmed.startsWith("{") -> {
                        val obj = JSONObject(trimmed)
                        obj.optJSONArray("strokes") ?: JSONArray().put(obj)
                    }
                    else -> null
                }
            }.getOrNull() ?: return emptyList()

            val result = ArrayList<DrawStroke>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i) ?: continue
                when (item) {
                    is JSONObject -> {
                        val strokeColor = item.optString("color_hex", "").takeIf { it.isNotBlank() }?.let { hex ->
                            AccentColorUtils.resolveFromHexOrAlias(hex)?.primaryArgb
                        } ?: defaultColorArgb
                        val width = item.optDouble("width", 4.2).toFloat().coerceIn(2.0f, 10.0f)
                        val type = item.optString("type", "").lowercase()
                        val parsed: DrawStroke? = when (type) {
                            "circle" -> buildCircleStroke(item, strokeColor, width, seed = i)
                            "arc" -> buildArcStroke(item, strokeColor, width, seed = i)
                            "line" -> buildLineStroke(item, strokeColor, width, seed = i)
                            else -> {
                                val ptsArr = item.optJSONArray("points")
                                val pts = parsePointArray(ptsArr)
                                if (pts.size >= 2) {
                                    DrawStroke(
                                        id = UUID.randomUUID().toString(),
                                        points = addOrganicJitter(pts, seed = i, closed = item.optBoolean("closed", false)),
                                        colorArgb = strokeColor,
                                        strokeWidthDp = width,
                                        closed = item.optBoolean("closed", false)
                                    )
                                } else {
                                    null
                                }
                            }
                        }
                        if (parsed != null) result.add(parsed)
                    }

                    is JSONArray -> {
                        val pts = parsePointArray(item)
                        if (pts.size >= 2) {
                            result.add(
                                DrawStroke(
                                    id = UUID.randomUUID().toString(),
                                    points = addOrganicJitter(pts, seed = i, closed = false),
                                    colorArgb = defaultColorArgb
                                )
                            )
                        }
                    }
                }
            }
            return result
        }

        private fun buildCircleStroke(obj: JSONObject, color: Long, width: Float, seed: Int): DrawStroke {
            val cx = obj.optDouble("cx", 0.5).toFloat().coerceIn(0.05f, 0.95f)
            val cy = obj.optDouble("cy", 0.5).toFloat().coerceIn(0.05f, 0.95f)
            val rx = obj.optDouble("rx", obj.optDouble("r", 0.14)).toFloat().coerceIn(0.01f, 0.48f)
            val ry = obj.optDouble("ry", obj.optDouble("r", 0.14) * 1.65).toFloat().coerceIn(0.01f, 0.48f)
            val steps = 28
            val pts = (0 until steps).map { idx ->
                val theta = (2.0 * PI * idx / steps)
                val wobble = 1.0f + 0.025f * sin(theta * 3.0 + seed).toFloat()
                NormalizedDrawPoint(
                    x = (cx + rx * wobble * cos(theta).toFloat()).coerceIn(0.02f, 0.98f),
                    y = (cy + ry * wobble * sin(theta).toFloat()).coerceIn(0.02f, 0.98f)
                )
            }
            return DrawStroke(UUID.randomUUID().toString(), pts, color, width, closed = true)
        }

        private fun buildArcStroke(obj: JSONObject, color: Long, width: Float, seed: Int): DrawStroke {
            val cx = obj.optDouble("cx", 0.5).toFloat().coerceIn(0.05f, 0.95f)
            val cy = obj.optDouble("cy", 0.5).toFloat().coerceIn(0.05f, 0.95f)
            val rx = obj.optDouble("rx", obj.optDouble("r", 0.12)).toFloat().coerceIn(0.01f, 0.48f)
            val ry = obj.optDouble("ry", obj.optDouble("r", 0.12)).toFloat().coerceIn(0.01f, 0.48f)
            val startDeg = obj.optDouble("start_deg", 15.0)
            val sweepDeg = obj.optDouble("sweep_deg", 150.0)
            val steps = 18
            val pts = (0..steps).map { idx ->
                val deg = startDeg + sweepDeg * (idx.toDouble() / steps.toDouble())
                val rad = Math.toRadians(deg)
                val wobble = 1.0f + 0.02f * cos(rad * 2.0 + seed).toFloat()
                NormalizedDrawPoint(
                    x = (cx + rx * wobble * cos(rad).toFloat()).coerceIn(0.02f, 0.98f),
                    y = (cy + ry * wobble * sin(rad).toFloat()).coerceIn(0.02f, 0.98f)
                )
            }
            return DrawStroke(UUID.randomUUID().toString(), pts, color, width, closed = false)
        }

        private fun buildLineStroke(obj: JSONObject, color: Long, width: Float, seed: Int): DrawStroke {
            val x1 = obj.optDouble("x1", 0.3).toFloat().coerceIn(0.02f, 0.98f)
            val y1 = obj.optDouble("y1", 0.5).toFloat().coerceIn(0.02f, 0.98f)
            val x2 = obj.optDouble("x2", 0.7).toFloat().coerceIn(0.02f, 0.98f)
            val y2 = obj.optDouble("y2", 0.5).toFloat().coerceIn(0.02f, 0.98f)
            val raw = (0..8).map { i ->
                val t = i / 8f
                NormalizedDrawPoint(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t)
            }
            return DrawStroke(UUID.randomUUID().toString(), addOrganicJitter(raw, seed, closed = false), color, width, closed = false)
        }

        private fun parsePointArray(arr: JSONArray?): List<NormalizedDrawPoint> {
            if (arr == null) return emptyList()
            val out = ArrayList<NormalizedDrawPoint>(arr.length())
            for (i in 0 until arr.length()) {
                when (val pt = arr.opt(i)) {
                    is JSONArray -> if (pt.length() >= 2) {
                        out.add(
                            NormalizedDrawPoint(
                                x = pt.optDouble(0, 0.5).toFloat().coerceIn(0.02f, 0.98f),
                                y = pt.optDouble(1, 0.5).toFloat().coerceIn(0.02f, 0.98f)
                            )
                        )
                    }
                    is JSONObject -> {
                        out.add(
                            NormalizedDrawPoint(
                                x = pt.optDouble("x", 0.5).toFloat().coerceIn(0.02f, 0.98f),
                                y = pt.optDouble("y", 0.5).toFloat().coerceIn(0.02f, 0.98f)
                            )
                        )
                    }
                }
            }
            return out
        }

        /**
         * Adds tiny smooth organic hand-wobble (~0.25% screen width) so hand-drawn strokes look lively.
         */
        fun addOrganicJitter(
            points: List<NormalizedDrawPoint>,
            seed: Int,
            closed: Boolean
        ): List<NormalizedDrawPoint> {
            if (points.size <= 2) return points
            return points.mapIndexed { idx, pt ->
                if (!closed && (idx == 0 || idx == points.lastIndex)) {
                    pt
                } else {
                    val phase = (idx * 1.7 + seed * 2.3)
                    val jx = (sin(phase) * 0.0022).toFloat()
                    val jy = (cos(phase * 1.3) * 0.0022).toFloat()
                    NormalizedDrawPoint(
                        x = (pt.x + jx).coerceIn(0.02f, 0.98f),
                        y = (pt.y + jy).coerceIn(0.02f, 0.98f)
                    )
                }
            }
        }
    }
}
