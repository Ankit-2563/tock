package com.tock

import android.content.Context
import android.graphics.*
import android.view.View
import java.util.Calendar
import kotlin.math.min

object TockWidgetRenderer {

    fun render(
        context: Context,
        width: Int,
        height: Int,
        use24Hour: Boolean
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cal = Calendar.getInstance()
        val rawHour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)

        val hour = if (use24Hour) {
            rawHour
        } else {
            val mod = rawHour % 12
            if (mod == 0) 12 else mod
        }

        val d0 = hour / 10
        val d1 = hour % 10
        val d2 = minute / 10
        val d3 = minute % 10

        val density = context.resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()

        val cornerRadius = min(28f * density, min(w, h) * 0.22f)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), cornerRadius, cornerRadius, bgPaint)

        val isStacked = (w / h) < 1.45f
        if (isStacked) {
            renderStackedDefault(canvas, w, h, d0, d1, d2, d3)
        } else {
            renderHorizontal(context, canvas, w, h, d0, d1, d2, d3)
        }

        return bmp
    }

    private fun renderStackedDefault(
        canvas: Canvas,
        w: Float,
        h: Float,
        d0: Int,
        d1: Int,
        d2: Int,
        d3: Int
    ) {
        val centerX = w / 2f
        val centerY = h / 2f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            color = Color.WHITE
        }
        val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        val availW = w * 0.82f
        val availH = h * 0.42f

        val testSize = 200f
        paint.textSize = testSize
        val testRefW = paint.measureText("0")
        val digitGap = testRefW * 0.12f
        val testRowW = testRefW * 2f + digitGap
        val rawDigitH = testSize * 0.72f

        val scale = min(availW / testRowW, availH / rawDigitH)
        val finalSize = testSize * scale
        paint.textSize = finalSize

        val slotW = paint.measureText("0")
        val finalDigitGap = slotW * 0.12f
        val rowW = slotW * 2f + finalDigitGap
        val startX = (w - rowW) / 2f

        val slot0X = startX
        val slot1X = slot0X + slotW + finalDigitGap
        val digitH = finalSize * 0.72f

        val topBaseline = centerY - (h * 0.035f)
        canvas.drawText(d0.toString(), slot0X, topBaseline, paint)
        canvas.drawText(d1.toString(), slot1X, topBaseline, paint)

        val bottomBaseline = centerY + digitH + (h * 0.035f)
        canvas.drawText(d2.toString(), slot0X, bottomBaseline, paint)
        canvas.drawText(d3.toString(), slot1X, bottomBaseline, paint)

        val dotR = min(w, h) * 0.042f
        val dotGap = dotR * 2.8f
        canvas.drawCircle(centerX - (dotGap / 2f), centerY, dotR, colonPaint)
        canvas.drawCircle(centerX + (dotGap / 2f), centerY, dotR, colonPaint)
    }

    private fun renderHorizontal(
        context: Context,
        canvas: Canvas,
        w: Float,
        h: Float,
        d0: Int,
        d1: Int,
        d2: Int,
        d3: Int
    ) {
        val view = TockClockView(context).apply {
            isPreview = true
            mockTime = Pair((d0 * 10) + d1, (d2 * 10) + d3)
            set24Hour(true)
            setBurnInProtection(false)
        }

        val wSpec = View.MeasureSpec.makeMeasureSpec(w.toInt(), View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(h.toInt(), View.MeasureSpec.EXACTLY)
        view.measure(wSpec, hSpec)
        view.layout(0, 0, w.toInt(), h.toInt())
        view.draw(canvas)
    }
}
