package com.tock

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * TockClockView serves as a standalone canvas-based fallback clock view.
 */
class TockClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var isPreview = false
    var mockTime: Pair<Int, Int>? = null

    // ── Digit Transition State ──────────────────────────────────
    private var displayedDigits = intArrayOf(-1, -1, -1, -1)
    private var targetDigits = intArrayOf(0, 0, 0, 0)
    private var digitAnimProgress = floatArrayOf(1f, 1f, 1f, 1f)
    private var digitAnimator: ValueAnimator? = null

    // ── Paints ──────────────────────────────────────────────────
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val periodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
    }

    // ── State ───────────────────────────────────────────────────
    private var use24Hour = true
    private var burnInProtection = true
    private var lowPower = false
    private var batteryPercent = -1
    private var isCharging = false

    private val calendar = Calendar.getInstance()
    private val timeHandler = Handler(Looper.getMainLooper())
    private val burnInHandler = Handler(Looper.getMainLooper())

    private var burnInOffsetX = 0f
    private var burnInOffsetY = 0f

    var onOpenSettingsListener: (() -> Unit)? = null
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onOpenSettingsListener?.invoke()
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            onOpenSettingsListener?.invoke()
        }
    })

    private val timeTicker = object : Runnable {
        override fun run() {
            updateTime(animate = true)
            val now = System.currentTimeMillis()
            val delay = 60000L - (now % 60000L)
            timeHandler.postDelayed(this, max(delay, 500L))
        }
    }

    private val burnInTicker = object : Runnable {
        override fun run() {
            if (burnInProtection) {
                shiftBurnIn()
                invalidate()
            }
            burnInHandler.postDelayed(this, 60000L)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        digitPaint.color = Color.WHITE
        colonPaint.color = Color.WHITE
        periodPaint.color = Color.WHITE
    }

    fun set24Hour(v: Boolean) {
        use24Hour = v
        updateTime(animate = false)
        invalidate()
    }

    fun setBurnInProtection(v: Boolean) {
        burnInProtection = v
        if (!v) {
            burnInOffsetX = 0f
            burnInOffsetY = 0f
        }
        invalidate()
    }

    fun setLowPower(v: Boolean) {
        lowPower = v
        invalidate()
    }

    fun setBattery(percent: Int, charging: Boolean) {
        batteryPercent = percent
        isCharging = charging
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isPreview) {
            updateTime(animate = false)
            timeHandler.post(timeTicker)
            burnInHandler.postDelayed(burnInTicker, 60000L)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        timeHandler.removeCallbacks(timeTicker)
        burnInHandler.removeCallbacks(burnInTicker)
        digitAnimator?.cancel()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isPreview) return false
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
    }

    private fun shiftBurnIn() {
        val density = resources.displayMetrics.density
        val maxShift = 4f * density
        burnInOffsetX = ((Math.random() * 2 - 1) * maxShift).toFloat()
        burnInOffsetY = ((Math.random() * 2 - 1) * maxShift).toFloat()
    }

    private fun updateTime(animate: Boolean) {
        calendar.timeInMillis = System.currentTimeMillis()

        var hour = if (use24Hour) {
            calendar.get(Calendar.HOUR_OF_DAY)
        } else {
            val h = calendar.get(Calendar.HOUR)
            if (h == 0) 12 else h
        }
        val minute = calendar.get(Calendar.MINUTE)

        val newTarget = intArrayOf(
            hour / 10,
            hour % 10,
            minute / 10,
            minute % 10
        )

        if (displayedDigits[0] == -1 || !animate) {
            System.arraycopy(newTarget, 0, displayedDigits, 0, 4)
            System.arraycopy(newTarget, 0, targetDigits, 0, 4)
            digitAnimProgress.fill(1f)
            invalidate()
            return
        }

        var anyChanged = false
        for (i in 0 until 4) {
            if (displayedDigits[i] != newTarget[i]) {
                anyChanged = true
            }
        }

        if (anyChanged) {
            System.arraycopy(newTarget, 0, targetDigits, 0, 4)
            digitAnimator?.cancel()
            digitAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380L
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    for (i in 0 until 4) {
                        if (displayedDigits[i] != targetDigits[i]) {
                            digitAnimProgress[i] = f
                        }
                    }
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        System.arraycopy(targetDigits, 0, displayedDigits, 0, 4)
                        digitAnimProgress.fill(1f)
                        invalidate()
                    }
                })
                start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        if (burnInProtection) {
            canvas.translate(burnInOffsetX, burnInOffsetY)
        }

        val w = width.toFloat()
        val h = height.toFloat()

        val cal = if (mockTime != null) {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, mockTime!!.first)
                set(Calendar.MINUTE, mockTime!!.second)
            }
        } else if (isPreview) {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 41)
            }
        } else {
            calendar
        }

        val hour = if (use24Hour) {
            cal.get(Calendar.HOUR_OF_DAY)
        } else {
            val hVal = cal.get(Calendar.HOUR)
            if (hVal == 0) 12 else hVal
        }
        val minute = cal.get(Calendar.MINUTE)

        val d0 = if (displayedDigits[0] != -1 && !isPreview) displayedDigits[0] else hour / 10
        val d1 = if (displayedDigits[1] != -1 && !isPreview) displayedDigits[1] else hour % 10
        val d2 = if (displayedDigits[2] != -1 && !isPreview) displayedDigits[2] else minute / 10
        val d3 = if (displayedDigits[3] != -1 && !isPreview) displayedDigits[3] else minute % 10

        val period = if (!use24Hour) {
            if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"
        } else null

        drawNoDrama(canvas, w, h, d0, d1, d2, d3, period)
        canvas.restore()
    }

    private fun drawAnimatedTextDigit(
        canvas: Canvas,
        index: Int,
        fromDigit: Int,
        x: Float,
        baselineY: Float,
        paint: Paint,
        slotW: Float,
        digitHeight: Float
    ) {
        val target = targetDigits[index]
        val progress = digitAnimProgress[index]

        if (fromDigit == target || progress >= 1f) {
            val dw = paint.measureText(target.toString())
            canvas.drawText(target.toString(), x + (slotW - dw) / 2f, baselineY, paint)
            return
        }

        canvas.save()
        canvas.clipRect(x, baselineY - digitHeight * 1.1f, x + slotW, baselineY + digitHeight * 0.4f)

        val oldY = baselineY - (progress * digitHeight)
        val oldAlpha = paint.alpha
        paint.alpha = ((1f - progress) * 255).toInt().coerceIn(0, 255)
        val oldW = paint.measureText(fromDigit.toString())
        canvas.drawText(fromDigit.toString(), x + (slotW - oldW) / 2f, oldY, paint)

        val newY = baselineY + ((1f - progress) * digitHeight)
        paint.alpha = (progress * 255).toInt().coerceIn(0, 255)
        val newW = paint.measureText(target.toString())
        canvas.drawText(target.toString(), x + (slotW - newW) / 2f, newY, paint)

        paint.alpha = oldAlpha
        canvas.restore()
    }

    private fun drawNoDrama(
        canvas: Canvas,
        w: Float,
        h: Float,
        d0: Int,
        d1: Int,
        d2: Int,
        d3: Int,
        period: String?
    ) {
        val density = resources.displayMetrics.density
        val fontSize = min(w * 0.22f, h * 0.58f)
        digitPaint.textSize = fontSize
        colonPaint.textSize = fontSize
        periodPaint.textSize = fontSize * 0.35f

        val fm = digitPaint.fontMetrics
        val slotW = digitPaint.measureText("0")
        val colonW = colonPaint.measureText(":")
        val amText = period ?: ""
        val amW = if (period != null) periodPaint.measureText(amText) else 0f
        val amGap = if (period != null) max(6f * density, slotW * 0.14f) else 0f

        val totalW = (slotW * 4f) + colonW + amGap + amW
        val startX = (w - totalW) / 2f

        val slot0X = startX
        val slot1X = slot0X + slotW
        val colonX = slot1X + slotW
        val slot2X = colonX + colonW
        val slot3X = slot2X + slotW
        val amX = slot3X + slotW + amGap

        val textHeight = -fm.ascent
        val baselineY = (h / 2f) + (textHeight / 2f) - (fm.descent * 0.25f)

        drawAnimatedTextDigit(canvas, 0, d0, slot0X, baselineY, digitPaint, slotW, textHeight)
        drawAnimatedTextDigit(canvas, 1, d1, slot1X, baselineY, digitPaint, slotW, textHeight)
        canvas.drawText(":", colonX, baselineY, colonPaint)
        drawAnimatedTextDigit(canvas, 2, d2, slot2X, baselineY, digitPaint, slotW, textHeight)
        drawAnimatedTextDigit(canvas, 3, d3, slot3X, baselineY, digitPaint, slotW, textHeight)

        if (period != null) {
            canvas.drawText(amText, amX, baselineY, periodPaint)
        }
    }
}
