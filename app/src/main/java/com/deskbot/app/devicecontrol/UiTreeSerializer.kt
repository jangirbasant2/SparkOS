package com.deskbot.app.devicecontrol

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Platform-independent representation of a single raw Android UI node so accessibility tree
 * flattening, filtering, normalization, and gesture math run cleanly under pure JVM tests.
 */
data class RawUiNodeInfo(
    val viewId: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val packageName: String? = null,
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val isFocused: Boolean = false,
    val isVisibleToUser: Boolean = true,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
)

data class SerializedUiElement(
    val index: Int,
    val viewId: String?,
    val text: String?,
    val desc: String?,
    val shortType: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val centerXNorm: Float,
    val centerYNorm: Float,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class SerializedScreenUi(
    val foregroundPackage: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val elements: List<SerializedUiElement>
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        for (el in elements) {
            val item = JSONObject()
                .put("id", el.index)
                .put("clickable", el.clickable)
                .put("editable", el.editable)
                .put("scrollable", el.scrollable)
                .put("x", round3(el.centerXNorm))
                .put("y", round3(el.centerYNorm))
            if (!el.text.isNullOrBlank()) item.put("text", el.text)
            if (!el.desc.isNullOrBlank()) item.put("desc", el.desc)
            if (!el.viewId.isNullOrBlank()) item.put("view_id", el.viewId)
            if (el.shortType.isNotBlank()) item.put("type", el.shortType)
            if (el.focused) item.put("focused", true)
            arr.put(item)
        }
        return JSONObject()
            .put("status", "ok")
            .put("foreground_package", foregroundPackage)
            .put("screen_width", screenWidth)
            .put("screen_height", screenHeight)
            .put("element_count", elements.size)
            .put("elements", arr)
    }

    private fun round3(v: Float): Double = ((v * 1000.0).toInt()) / 1000.0
}

data class SwipeSegment(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val startXNorm: Float,
    val startYNorm: Float,
    val endXNorm: Float,
    val endYNorm: Float
)

/**
 * Pure Kotlin UI-tree serializer and normalized touch-coordinate geometry helpers.
 */
object UiTreeSerializer {
    const val DEFAULT_MAX_ELEMENTS = 60

    fun serializeUiElements(
        rawNodes: List<RawUiNodeInfo>,
        foregroundPackage: String,
        screenWidth: Int,
        screenHeight: Int,
        maxElements: Int = DEFAULT_MAX_ELEMENTS
    ): SerializedScreenUi {
        val safeW = screenWidth.coerceAtLeast(1)
        val safeH = screenHeight.coerceAtLeast(1)
        val filtered = ArrayList<SerializedUiElement>(minOf(maxElements, rawNodes.size))

        for (raw in rawNodes) {
            if (!raw.isVisibleToUser) continue
            val width = raw.right - raw.left
            val height = raw.bottom - raw.top
            if (width <= 4 || height <= 4) continue

            val cleanText = raw.text?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
            val cleanDesc = raw.contentDescription?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
            val cleanViewId = raw.viewId?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
            val meaningful = raw.isClickable ||
                raw.isEditable ||
                raw.isScrollable ||
                raw.isFocused ||
                cleanText != null ||
                cleanDesc != null
            if (!meaningful) continue

            val cx = ((raw.left + raw.right) * 0.5f / safeW.toFloat()).coerceIn(0f, 1f)
            val cy = ((raw.top + raw.bottom) * 0.5f / safeH.toFloat()).coerceIn(0f, 1f)
            val shortType = raw.className?.substringAfterLast('.')?.trim().orEmpty()

            filtered.add(
                SerializedUiElement(
                    index = filtered.size,
                    viewId = cleanViewId,
                    text = cleanText,
                    desc = cleanDesc,
                    shortType = shortType,
                    clickable = raw.isClickable,
                    editable = raw.isEditable,
                    scrollable = raw.isScrollable,
                    focused = raw.isFocused,
                    centerXNorm = cx,
                    centerYNorm = cy,
                    left = raw.left,
                    top = raw.top,
                    right = raw.right,
                    bottom = raw.bottom
                )
            )
            if (filtered.size >= maxElements) break
        }

        return SerializedScreenUi(
            foregroundPackage = foregroundPackage.ifBlank { "unknown" },
            screenWidth = safeW,
            screenHeight = safeH,
            elements = filtered
        )
    }

    fun normToPixel(
        xNorm: Float,
        yNorm: Float,
        screenWidth: Int,
        screenHeight: Int
    ): Pair<Float, Float> {
        val maxW = (screenWidth - 1).coerceAtLeast(1).toFloat()
        val maxH = (screenHeight - 1).coerceAtLeast(1).toFloat()
        val px = (xNorm.coerceIn(0f, 1f) * maxW).coerceIn(1f, maxW)
        val py = (yNorm.coerceIn(0f, 1f) * maxH).coerceIn(1f, maxH)
        return px to py
    }

    fun computeSwipeSegment(
        direction: String,
        distanceRatio: Float?,
        screenWidth: Int,
        screenHeight: Int
    ): SwipeSegment? {
        val dir = direction.trim().uppercase(Locale.US)
        val dist = (distanceRatio ?: 0.55f).coerceIn(0.15f, 0.85f)
        val half = dist * 0.5f
        val (sxN, syN, exN, eyN) = when (dir) {
            "UP" -> Quad(0.5f, 0.5f + half, 0.5f, 0.5f - half)
            "DOWN" -> Quad(0.5f, 0.5f - half, 0.5f, 0.5f + half)
            "LEFT" -> Quad(0.5f + half, 0.5f, 0.5f - half, 0.5f)
            "RIGHT" -> Quad(0.5f - half, 0.5f, 0.5f + half, 0.5f)
            else -> return null
        }
        val (sx, sy) = normToPixel(sxN, syN, screenWidth, screenHeight)
        val (ex, ey) = normToPixel(exN, eyN, screenWidth, screenHeight)
        return SwipeSegment(
            startX = sx,
            startY = sy,
            endX = ex,
            endY = ey,
            startXNorm = sxN,
            startYNorm = syN,
            endXNorm = exN,
            endYNorm = eyN
        )
    }

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
}
