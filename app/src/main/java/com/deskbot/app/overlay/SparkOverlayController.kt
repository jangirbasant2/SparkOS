package com.deskbot.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.deskbot.app.MainActivity
import com.deskbot.app.avatar.engine.AvatarFaceExpression
import com.deskbot.app.avatar.engine.AvatarResolvedState
import com.deskbot.app.core.config.AccentColorUtils
import com.deskbot.app.core.config.AvatarPalette
import com.deskbot.app.core.config.ResolvedAccentTheme
import com.deskbot.app.devicecontrol.OverlayActionFeedback
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Manages Spark's draggable floating mini pixel-face bubble (`SYSTEM_ALERT_WINDOW`),
 * compact action pill menu (`Mute Mic`, `Stop Control`, `Full Screen`, `Disconnect`),
 * and non-touchable neon-lime touch-ring/swipe feedback indicator when automating apps.
 */
class SparkOverlayController(
    context: Context,
    private val onToggleMute: () -> Unit,
    private val onStopControl: () -> Unit,
    private val onRequestFullScreen: () -> Unit,
    private val onDisconnectVoice: () -> Unit
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isMinimizedOverlayVisible = MutableStateFlow(false)
    val isMinimizedOverlayVisible: StateFlow<Boolean> = _isMinimizedOverlayVisible.asStateFlow()

    private var rootLayout: LinearLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var miniFaceView: MiniSparkFaceView? = null
    private var pillMenuRow: LinearLayout? = null
    private var muteBtnText: TextView? = null
    private var menuExpanded = false

    private var feedbackView: ActionFeedbackOverlayView? = null
    private var feedbackParams: WindowManager.LayoutParams? = null
    private val dismissFeedbackRunnable = Runnable { removeActionFeedbackInternal() }

    @Volatile
    private var latestPalette: AvatarPalette = AvatarPalette.NEON_LIME
    @Volatile
    private var latestAccentTheme: ResolvedAccentTheme = AccentColorUtils.fromPalette(AvatarPalette.NEON_LIME)
    @Volatile
    private var latestResolved: AvatarResolvedState = AvatarResolvedState()
    @Volatile
    private var latestVoiceState: VoiceState = VoiceState.OFFLINE
    @Volatile
    private var latestMuted: Boolean = false

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(appContext)

    fun showFloatingBubble() {
        mainHandler.post {
            if (!canDrawOverlays()) {
                Log.w(TAG, "Cannot show floating bubble: SYSTEM_ALERT_WINDOW not granted")
                return@post
            }
            if (rootLayout != null) {
                miniFaceView?.invalidate()
                return@post
            }

            val container = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val bubble = MiniSparkFaceView(appContext).apply {
                val wPx = dp(82)
                val hPx = dp(52)
                layoutParams = LinearLayout.LayoutParams(wPx, hPx)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(0xF0050708.toInt())
                    setStroke(dp(2), latestAccentTheme.primaryArgb.toInt())
                }
            }

            val menuRow = buildPillMenuRow()
            menuRow.visibility = View.GONE

            container.addView(bubble)
            container.addView(menuRow)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(28)
                y = dp(48)
            }

            attachDragAndTapListener(bubble, params)

            runCatching {
                windowManager.addView(container, params)
                rootLayout = container
                bubbleParams = params
                miniFaceView = bubble
                pillMenuRow = menuRow
                menuExpanded = false
                _isMinimizedOverlayVisible.value = true
                Log.i(TAG, "Floating mini Spark overlay displayed")
            }.onFailure {
                Log.e(TAG, "Failed adding floating bubble overlay", it)
            }
        }
    }

    fun hideFloatingBubble() {
        mainHandler.post {
            val existing = rootLayout ?: return@post
            runCatching { windowManager.removeView(existing) }
            rootLayout = null
            bubbleParams = null
            miniFaceView = null
            pillMenuRow = null
            muteBtnText = null
            menuExpanded = false
            _isMinimizedOverlayVisible.value = false
            Log.i(TAG, "Floating mini Spark overlay hidden")
        }
    }

    fun updateLiveVisuals(
        resolved: AvatarResolvedState,
        palette: AvatarPalette,
        voiceState: VoiceState,
        isMuted: Boolean,
        accentTheme: ResolvedAccentTheme = AccentColorUtils.fromPalette(palette)
    ) {
        latestResolved = resolved
        latestPalette = palette
        latestAccentTheme = accentTheme
        latestVoiceState = voiceState
        latestMuted = isMuted

        if (rootLayout == null) return
        mainHandler.post {
            val primaryColorInt = accentTheme.primaryArgb.toInt()
            val bg = miniFaceView?.background as? GradientDrawable
            bg?.setStroke(dp(2), primaryColorInt)
            miniFaceView?.updateVisualState(resolved, accentTheme, voiceState, isMuted)
            muteBtnText?.text = if (isMuted) "UNMUTE" else "MUTE MIC"
            muteBtnText?.setTextColor(if (isMuted) 0xFFFFB800.toInt() else primaryColorInt)
        }
    }

    fun showActionFeedback(feedback: OverlayActionFeedback) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            mainHandler.removeCallbacks(dismissFeedbackRunnable)

            val view = feedbackView ?: ActionFeedbackOverlayView(appContext).also { created ->
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                runCatching {
                    windowManager.addView(created, params)
                    feedbackView = created
                    feedbackParams = params
                }.onFailure {
                    Log.w(TAG, "Unable to attach touch-feedback overlay: ${it.message}")
                    return@post
                }
            }

            view.setFeedback(feedback, Color.parseColor("#B8FF00"))
            mainHandler.postDelayed(dismissFeedbackRunnable, FEEDBACK_DURATION_MS)
        }
    }

    private fun removeActionFeedbackInternal() {
        val v = feedbackView ?: return
        runCatching { windowManager.removeView(v) }
        feedbackView = null
        feedbackParams = null
    }

    private fun buildPillMenuRow(): LinearLayout {
        val row = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
            layoutParams = lp
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xF20B0F13.toInt())
                setStroke(dp(1), 0xFF28343E.toInt())
            }
        }

        val muteBtn = makeMenuChip(if (latestMuted) "UNMUTE" else "MUTE MIC", 0xFFB8FF00.toInt()) {
            onToggleMute()
        }.also { muteBtnText = it }

        val stopBtn = makeMenuChip("STOP CTRL", 0xFFFFB800.toInt()) {
            onStopControl()
            showActionFeedback(OverlayActionFeedback(label = "SPARK: CONTROL STOPPED", xNorm = 0.5f, yNorm = 0.15f))
            toggleMenuVisibility(forceHide = true)
        }

        val fullBtn = makeMenuChip("FULL SCREEN", Color.WHITE) {
            hideFloatingBubble()
            onRequestFullScreen()
            val intent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            appContext.startActivity(intent)
        }

        val discBtn = makeMenuChip("DISCONNECT", 0xFFFF5F7E.toInt()) {
            hideFloatingBubble()
            onDisconnectVoice()
        }

        row.addView(muteBtn)
        row.addView(stopBtn)
        row.addView(fullBtn)
        row.addView(discBtn)
        return row
    }

    private fun makeMenuChip(
        label: String,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(appContext).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(8), dp(5), dp(8), dp(5))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            layoutParams = lp
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(0xFF161E25.toInt())
                setStroke(dp(1), 0xFF2B3844.toInt())
            }
            setOnClickListener { onClick() }
        }
    }

    private fun toggleMenuVisibility(forceHide: Boolean = false) {
        menuExpanded = if (forceHide) false else !menuExpanded
        pillMenuRow?.visibility = if (menuExpanded) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapListener(
        targetView: View,
        params: WindowManager.LayoutParams
    ) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        targetView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        rootLayout?.let { runCatching { windowManager.updateViewLayout(it, params) } }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleMenuVisibility()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            appContext.resources.displayMetrics
        ).toInt()

    /**
     * Compact crisp pixel-art face view drawn natively via Android Canvas inside the floating bubble.
     */
    private class MiniSparkFaceView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var resolved = AvatarResolvedState()
        private var accentTheme = AccentColorUtils.fromPalette(AvatarPalette.NEON_LIME)
        private var voiceState = VoiceState.OFFLINE
        private var isMuted = false

        fun updateVisualState(
            resolvedState: AvatarResolvedState,
            theme: ResolvedAccentTheme,
            vState: VoiceState,
            muted: Boolean
        ) {
            resolved = resolvedState
            accentTheme = theme
            voiceState = vState
            isMuted = muted
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val primaryColor = accentTheme.primaryArgb.toInt()
            val eyeW = w * 0.20f
            val eyeH = when {
                resolved.expression == AvatarFaceExpression.SLEEPY -> h * 0.10f
                resolved.expression == AvatarFaceExpression.WINK -> h * 0.28f
                else -> h * 0.34f
            }
            val leftX = w * 0.22f
            val rightX = w * 0.58f
            val eyeY = h * 0.25f

            paint.style = Paint.Style.FILL
            paint.color = primaryColor
            canvas.drawRect(leftX, eyeY, leftX + eyeW, eyeY + eyeH, paint)
            val rightHeight = if (resolved.expression == AvatarFaceExpression.WINK) h * 0.10f else eyeH
            canvas.drawRect(rightX, eyeY, rightX + eyeW, eyeY + rightHeight, paint)

            // Speaking / listening pulse mouth bar along bottom
            val barColor = when {
                isMuted -> 0xFFFFB800.toInt()
                voiceState == VoiceState.SPEAKING -> Color.WHITE
                voiceState == VoiceState.LISTENING -> primaryColor
                else -> 0xFF566673.toInt()
            }
            paint.color = barColor
            val mouthSpread = if (voiceState == VoiceState.SPEAKING && resolved.mouthShape.name != "CLOSED") {
                w * 0.32f
            } else {
                w * 0.18f
            }
            val mouthH = if (voiceState == VoiceState.SPEAKING) h * 0.12f else h * 0.08f
            val mx = (w - mouthSpread) * 0.5f
            val my = h * 0.72f
            canvas.drawRect(mx, my, mx + mouthSpread, my + mouthH, paint)
        }
    }

    /**
     * Full-screen transparent click/swipe visual feedback ring + status badge.
     */
    private class ActionFeedbackOverlayView(context: Context) : View(context) {
        private var feedback: OverlayActionFeedback? = null
        private var accentColor: Int = Color.parseColor("#B8FF00")

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B8FF00")
            textSize = 30f
            typeface = android.graphics.Typeface.MONOSPACE
        }

        fun setFeedback(fb: OverlayActionFeedback, color: Int) {
            feedback = fb
            accentColor = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val fb = feedback ?: return
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)

            val sx = fb.xNorm.coerceIn(0f, 1f) * w
            val sy = fb.yNorm.coerceIn(0f, 1f) * h
            ringPaint.color = accentColor

            if (!fb.isSwipe) {
                canvas.drawCircle(sx, sy, 34f, ringPaint)
                fillPaint.color = Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                canvas.drawCircle(sx, sy, 22f, fillPaint)
            } else {
                val ex = fb.endXNorm.coerceIn(0f, 1f) * w
                val ey = fb.endYNorm.coerceIn(0f, 1f) * h
                ringPaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(sx, sy, ex, ey, ringPaint)
                val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                val arrowLen = 28.0
                val leftAngle = angle + Math.toRadians(150.0)
                val rightAngle = angle - Math.toRadians(150.0)
                canvas.drawLine(ex, ey, (ex + arrowLen * cos(leftAngle)).toFloat(), (ey + arrowLen * sin(leftAngle)).toFloat(), ringPaint)
                canvas.drawLine(ex, ey, (ex + arrowLen * cos(rightAngle)).toFloat(), (ey + arrowLen * sin(rightAngle)).toFloat(), ringPaint)
            }

            // Status pill near top-center
            val msg = fb.label.take(44)
            val tw = textPaint.measureText(msg)
            val padX = 24f
            val left = (w - tw) * 0.5f - padX
            val rect = RectF(left, 64f, left + tw + padX * 2f, 120f)
            fillPaint.color = 0xE6070A0D.toInt()
            canvas.drawRoundRect(rect, 18f, 18f, fillPaint)
            ringPaint.strokeWidth = 3f
            canvas.drawRoundRect(rect, 18f, 18f, ringPaint)
            textPaint.color = accentColor
            canvas.drawText(msg, left + padX, 102f, textPaint)
        }
    }

    companion object {
        private const val TAG = "SparkOverlay"
        private const val FEEDBACK_DURATION_MS = 750L
    }
}
