package com.deskbot.app.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Upgraded local-only Android [AccessibilityService] for Spark:
 * - Reads UI tree (`read_screen_ui`) up to 60 key elements with normalized center coordinates.
 * - Captures current screen via `AccessibilityService.takeScreenshot` on Android 11+ (`see_current_screen`).
 * - Dispatches clicks, taps, swipes, text input, and global navigation locally on this phone.
 * - Respects immediate cancellation whenever the user taps "Stop Control" on the floating bubble.
 */
class SparkAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val controlCancelled = AtomicBoolean(false)
    private val stopGeneration = AtomicInteger(0)

    @Volatile
    private var lastSerializedUi: SerializedScreenUi? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "SparkAccessibilityService connected (readUI=true, gestures=true, screenshot=${Build.VERSION.SDK_INT >= 30})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        Log.i(TAG, "SparkAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun requestStopControl() {
        controlCancelled.set(true)
        stopGeneration.incrementAndGet()
        Log.i(TAG, "Emergency Stop Control requested -> generation=${stopGeneration.get()}")
    }

    fun resetCancellationFlag() {
        controlCancelled.set(false)
    }

    fun readScreenUi(): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject()
                .put("status", "error")
                .put("message", "No active window root available right now.")
        val (screenW, screenH) = screenDimensions()
        val fgPkg = root.packageName?.toString()?.ifBlank { "unknown" } ?: "unknown"
        val rawNodes = collectRawNodes(root)
        val serialized = UiTreeSerializer.serializeUiElements(
            rawNodes = rawNodes,
            foregroundPackage = fgPkg,
            screenWidth = screenW,
            screenHeight = screenH
        )
        lastSerializedUi = serialized
        return serialized.toJson()
    }

    fun seeCurrentScreen(
        onPushJpegFrame: (ByteArray) -> Boolean
    ): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return JSONObject()
                .put("status", "error")
                .put("message", "see_current_screen requires Android 11 (API 30+).")
        }
        if (controlCancelled.get()) {
            return JSONObject().put("status", "cancelled").put("message", "Control cancelled by user.")
        }

        val myGen = stopGeneration.get()
        val latch = CountDownLatch(1)
        var resultJson = JSONObject()
            .put("status", "error")
            .put("message", "Screenshot timed out.")

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hwBitmap: Bitmap? = null
                        var softBitmap: Bitmap? = null
                        var scaledBitmap: Bitmap? = null
                        try {
                            val hwBuf = screenshot.hardwareBuffer
                            hwBitmap = Bitmap.wrapHardwareBuffer(hwBuf, screenshot.colorSpace)
                            hwBuf.close()
                            if (hwBitmap == null) {
                                resultJson = JSONObject().put("status", "error").put("message", "Unable to wrap screenshot buffer.")
                                return
                            }
                            softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            if (softBitmap == null) {
                                resultJson = JSONObject().put("status", "error").put("message", "Unable to copy software bitmap.")
                                return
                            }
                            val maxDim = MAX_SCREENSHOT_WIDTH
                            val targetBmp = if (softBitmap.width > maxDim) {
                                val targetH = ((softBitmap.height.toFloat() / softBitmap.width.toFloat()) * maxDim)
                                    .toInt()
                                    .coerceAtLeast(1)
                                scaledBitmap = Bitmap.createScaledBitmap(softBitmap, maxDim, targetH, true)
                                scaledBitmap
                            } else {
                                softBitmap
                            }
                            val bos = ByteArrayOutputStream(32 * 1024)
                            targetBmp.compress(Bitmap.CompressFormat.JPEG, SCREENSHOT_JPEG_QUALITY, bos)
                            val jpeg = bos.toByteArray()
                            val pushed = if (!controlCancelled.get() && stopGeneration.get() == myGen) {
                                onPushJpegFrame(jpeg)
                            } else {
                                false
                            }
                            resultJson = JSONObject()
                                .put("status", "ok")
                                .put("width", targetBmp.width)
                                .put("height", targetBmp.height)
                                .put("bytes", jpeg.size)
                                .put("pushed_to_live", pushed)
                        } catch (t: Throwable) {
                            resultJson = JSONObject()
                                .put("status", "error")
                                .put("message", t.message ?: "Screenshot processing error")
                        } finally {
                            scaledBitmap?.recycle()
                            softBitmap?.recycle()
                            hwBitmap?.recycle()
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        resultJson = JSONObject()
                            .put("status", "error")
                            .put("message", "Screenshot capture failed (code=$errorCode)")
                        latch.countDown()
                    }
                }
            )
            latch.await(1_600L, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            return JSONObject().put("status", "error").put("message", t.message ?: "Screenshot API failed")
        }
        return resultJson
    }

    fun clickElement(
        index: Int?,
        textQuery: String?,
        onFeedback: ((OverlayActionFeedback) -> Unit)? = null
    ): JSONObject {
        resetCancellationFlag()
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "error").put("message", "No active window root.")
        val (screenW, screenH) = screenDimensions()

        var matchedEl: SerializedUiElement? = null
        var matchedNode: AccessibilityNodeInfo? = null

        val pairs = collectNodesAndRaw(root)
        val liveSerialized = UiTreeSerializer.serializeUiElements(
            rawNodes = pairs.map { it.second },
            foregroundPackage = root.packageName?.toString().orEmpty(),
            screenWidth = screenW,
            screenHeight = screenH
        )

        if (index != null) {
            val fromLast = lastSerializedUi?.elements?.firstOrNull { it.index == index }
            val targetEl = fromLast ?: liveSerialized.elements.firstOrNull { it.index == index }
            if (targetEl != null) {
                matchedEl = targetEl
                matchedNode = findMatchingNodeForElement(pairs.map { it.first }, targetEl)
            }
        } else if (!textQuery.isNullOrBlank()) {
            val q = textQuery.trim().lowercase(Locale.US)
            val candidate = pairs.firstOrNull { (_, raw) ->
                raw.isVisibleToUser && (
                    raw.text?.trim()?.equals(q, ignoreCase = true) == true ||
                        raw.contentDescription?.trim()?.equals(q, ignoreCase = true) == true
                    )
            } ?: pairs.firstOrNull { (_, raw) ->
                raw.isVisibleToUser && (
                    raw.text?.lowercase(Locale.US)?.contains(q) == true ||
                        raw.contentDescription?.lowercase(Locale.US)?.contains(q) == true
                    )
            }
            if (candidate != null) {
                matchedNode = candidate.first
                val rect = Rect()
                candidate.first.getBoundsInScreen(rect)
                matchedEl = SerializedUiElement(
                    index = -1,
                    viewId = candidate.second.viewId,
                    text = candidate.second.text,
                    desc = candidate.second.contentDescription,
                    shortType = candidate.second.className.orEmpty(),
                    clickable = candidate.second.isClickable,
                    editable = candidate.second.isEditable,
                    scrollable = candidate.second.isScrollable,
                    focused = candidate.second.isFocused,
                    centerXNorm = ((rect.left + rect.right) * 0.5f / screenW.toFloat()).coerceIn(0f, 1f),
                    centerYNorm = ((rect.top + rect.bottom) * 0.5f / screenH.toFloat()).coerceIn(0f, 1f),
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom
                )
            }
        } else {
            return JSONObject().put("status", "error").put("message", "Provide index or text_query.")
        }

        val targetEl = matchedEl
            ?: return JSONObject()
                .put("status", "not_found")
                .put("message", "Element not found (index=$index, query=$textQuery). Call read_screen_ui again.")

        if (controlCancelled.get()) {
            return JSONObject().put("status", "cancelled").put("message", "Control stopped by user.")
        }

        var nativeClicked = false
        var cursor: AccessibilityNodeInfo? = matchedNode
        var hops = 0
        while (cursor != null && hops < 5) {
            if (cursor.isClickable && cursor.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                nativeClicked = true
                break
            }
            cursor = cursor.parent
            hops++
        }

        val labelText = (targetEl.text ?: targetEl.desc ?: textQuery ?: "#${targetEl.index}").take(28)
        if (!nativeClicked) {
            val dispatched = dispatchTapNorm(targetEl.centerXNorm, targetEl.centerYNorm)
            if (!dispatched) {
                return JSONObject().put("status", "error").put("message", "Failed to click or tap '$labelText'.")
            }
        }

        onFeedback?.invoke(
            OverlayActionFeedback(
                label = "SPARK: TAPPED \"${labelText.uppercase(Locale.US)}\"",
                isSwipe = false,
                xNorm = targetEl.centerXNorm,
                yNorm = targetEl.centerYNorm
            )
        )

        return JSONObject()
            .put("status", "ok")
            .put("clicked_label", labelText)
            .put("method", if (nativeClicked) "ACTION_CLICK" else "GESTURE_TAP")
            .put("x_norm", targetEl.centerXNorm.toDouble())
            .put("y_norm", targetEl.centerYNorm.toDouble())
    }

    fun tapScreen(
        xNorm: Float,
        yNorm: Float,
        onFeedback: ((OverlayActionFeedback) -> Unit)? = null
    ): JSONObject {
        resetCancellationFlag()
        val ok = dispatchTapNorm(xNorm, yNorm)
        val cx = xNorm.coerceIn(0f, 1f)
        val cy = yNorm.coerceIn(0f, 1f)
        if (ok) {
            onFeedback?.invoke(
                OverlayActionFeedback(
                    label = String.format(Locale.US, "SPARK: TAP (%.2f, %.2f)", cx, cy),
                    isSwipe = false,
                    xNorm = cx,
                    yNorm = cy
                )
            )
            return JSONObject()
                .put("status", "ok")
                .put("x_norm", cx.toDouble())
                .put("y_norm", cy.toDouble())
        }
        return JSONObject().put("status", "error").put("message", "Gesture tap failed or was cancelled.")
    }

    fun swipeScreen(
        direction: String,
        distanceRatio: Float?,
        onFeedback: ((OverlayActionFeedback) -> Unit)? = null
    ): JSONObject {
        resetCancellationFlag()
        val (screenW, screenH) = screenDimensions()
        val seg = UiTreeSerializer.computeSwipeSegment(direction, distanceRatio, screenW, screenH)
            ?: return JSONObject().put("status", "error").put("message", "Invalid swipe direction '$direction'. Use UP, DOWN, LEFT, RIGHT.")

        val path = Path().apply {
            moveTo(seg.startX, seg.startY)
            lineTo(seg.endX, seg.endY)
        }
        val ok = dispatchSingleStroke(path, durationMs = 280L)
        if (ok) {
            val dirLabel = direction.trim().uppercase(Locale.US)
            onFeedback?.invoke(
                OverlayActionFeedback(
                    label = "SPARK: SWIPE $dirLabel",
                    isSwipe = true,
                    xNorm = seg.startXNorm,
                    yNorm = seg.startYNorm,
                    endXNorm = seg.endXNorm,
                    endYNorm = seg.endYNorm
                )
            )
            return JSONObject()
                .put("status", "ok")
                .put("direction", dirLabel)
        }
        return JSONObject().put("status", "error").put("message", "Swipe gesture failed or was cancelled.")
    }

    fun typeText(
        text: String,
        submit: Boolean?,
        onFeedback: ((OverlayActionFeedback) -> Unit)? = null
    ): JSONObject {
        resetCancellationFlag()
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "error").put("message", "No active window root.")

        val targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return JSONObject()
                .put("status", "not_found")
                .put("message", "No focused or editable text field found on screen.")

        if (controlCancelled.get()) {
            return JSONObject().put("status", "cancelled").put("message", "Control stopped by user.")
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            return JSONObject().put("status", "error").put("message", "Field rejected ACTION_SET_TEXT.")
        }

        var submitted = false
        if (submit == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            submitted = targetNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        val (screenW, screenH) = screenDimensions()
        val rect = Rect()
        targetNode.getBoundsInScreen(rect)
        val cx = ((rect.left + rect.right) * 0.5f / screenW.toFloat()).coerceIn(0f, 1f)
        val cy = ((rect.top + rect.bottom) * 0.5f / screenH.toFloat()).coerceIn(0f, 1f)
        onFeedback?.invoke(
            OverlayActionFeedback(
                label = "SPARK: TYPED \"${text.take(20)}\"",
                isSwipe = false,
                xNorm = cx,
                yNorm = cy
            )
        )

        return JSONObject()
            .put("status", "ok")
            .put("typed_length", text.length)
            .put("submitted", submitted)
    }

    fun performNavigationAction(action: String): Pair<Boolean, String> {
        val normalized = action.trim().uppercase()
        val globalAction = when (normalized) {
            "HOME" -> GLOBAL_ACTION_HOME
            "BACK" -> GLOBAL_ACTION_BACK
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            "SCREENSHOT" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT
                } else {
                    return false to "Screenshot global action requires Android 9+."
                }
            }
            else -> return false to "Unsupported navigation action: $action"
        }

        val ok = performGlobalAction(globalAction)
        Log.i(TAG, "Accessibility global action $normalized -> ok=$ok")
        return if (ok) {
            true to "Executed $normalized"
        } else {
            false to "System rejected action $normalized"
        }
    }

    private fun dispatchTapNorm(xNorm: Float, yNorm: Float): Boolean {
        val (screenW, screenH) = screenDimensions()
        val (px, py) = UiTreeSerializer.normToPixel(xNorm, yNorm, screenW, screenH)
        val path = Path().apply { moveTo(px, py) }
        return dispatchSingleStroke(path, durationMs = 60L)
    }

    private fun dispatchSingleStroke(path: Path, durationMs: Long): Boolean {
        if (controlCancelled.get()) return false
        val myGen = stopGeneration.get()
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(25L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var completed = false

        val dispatchOk = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed = !controlCancelled.get() && stopGeneration.get() == myGen
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completed = false
                    latch.countDown()
                }
            },
            mainHandler
        )
        if (!dispatchOk) return false
        latch.await(1_200L, TimeUnit.MILLISECONDS)
        return completed
    }

    private fun screenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width().coerceAtLeast(1) to b.height().coerceAtLeast(1)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun collectRawNodes(root: AccessibilityNodeInfo): List<RawUiNodeInfo> {
        return collectNodesAndRaw(root).map { it.second }
    }

    private fun collectNodesAndRaw(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, RawUiNodeInfo>> {
        val out = ArrayList<Pair<AccessibilityNodeInfo, RawUiNodeInfo>>(96)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val rect = Rect()
        queue.add(root)
        while (queue.isNotEmpty() && out.size < 250) {
            val node = queue.removeFirst()
            node.getBoundsInScreen(rect)
            val raw = RawUiNodeInfo(
                viewId = node.viewIdResourceName,
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                className = node.className?.toString(),
                packageName = node.packageName?.toString(),
                isClickable = node.isClickable,
                isEditable = node.isEditable,
                isScrollable = node.isScrollable,
                isFocused = node.isFocused,
                isVisibleToUser = node.isVisibleToUser,
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom
            )
            out.add(node to raw)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return out
    }

    private fun findMatchingNodeForElement(
        nodes: List<AccessibilityNodeInfo>,
        el: SerializedUiElement
    ): AccessibilityNodeInfo? {
        val r = Rect()
        return nodes.firstOrNull { node ->
            node.getBoundsInScreen(r)
            kotlin.math.abs(r.left - el.left) <= 12 &&
                kotlin.math.abs(r.top - el.top) <= 12 &&
                kotlin.math.abs(r.right - el.right) <= 12 &&
                kotlin.math.abs(r.bottom - el.bottom) <= 12
        } ?: nodes.firstOrNull { node ->
            val t = node.text?.toString()?.trim()
            val d = node.contentDescription?.toString()?.trim()
            (el.text != null && el.text == t) || (el.desc != null && el.desc == d)
        }
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    companion object {
        private const val TAG = "SparkControl"
        private const val MAX_SCREENSHOT_WIDTH = 540
        private const val SCREENSHOT_JPEG_QUALITY = 65

        @Volatile
        var instance: SparkAccessibilityService? = null
            private set
    }
}
