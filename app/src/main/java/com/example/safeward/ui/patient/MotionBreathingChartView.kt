package com.example.safeward.ui.patient

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.example.safeward.R
import kotlin.math.max

/**
 * Dual-layer Canvas chart displaying:
 * - Patient motion variance bars (CSI variance)
 * - Smooth breathing rate overlay curve (RPM)
 */
class MotionBreathingChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var motionLevels: List<Float> = emptyList()     // 0.0 .. 1.0
    private var breathingRpm: List<Float> = emptyList()     // e.g. 10 .. 32

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.surface_warm_linen)
        strokeWidth = 2f
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val breathLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_soft_charcoal)
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_soft_charcoal)
        style = Paint.Style.FILL
    }

    private val dotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted_slate)
        textSize = 24f
    }

    private val breathPath = Path()
    private val barRect = RectF()

    fun setData(motion: List<Float>, breathing: List<Float>) {
        motionLevels = motion
        breathingRpm = breathing
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val padLeft = 64f
        val padRight = 24f
        val padTop = 28f
        val padBottom = 38f

        val chartW = width - padLeft - padRight
        val chartH = height - padTop - padBottom
        if (chartW <= 0f || chartH <= 0f) return

        // Grid lines
        for (i in 0..2) {
            val y = padTop + chartH * (i / 2f)
            canvas.drawLine(padLeft, y, padLeft + chartW, y, gridPaint)
        }

        labelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("30", padLeft - 10f, padTop + 8f, labelPaint)
        canvas.drawText("20", padLeft - 10f, padTop + chartH / 2f + 8f, labelPaint)
        canvas.drawText("10", padLeft - 10f, padTop + chartH + 8f, labelPaint)

        val count = max(motionLevels.size, breathingRpm.size)
        if (count == 0) return

        // 1. Draw motion variance bars
        val slotW = chartW / max(1, count)
        val barW = slotW * 0.56f
        for (i in motionLevels.indices) {
            val value = motionLevels[i].coerceIn(0.03f, 1.0f)
            val left = padLeft + i * slotW + (slotW - barW) / 2f
            val top = padTop + chartH * (1f - value)
            val bottom = padTop + chartH

            barPaint.color = ContextCompat.getColor(
                context,
                when {
                    value >= 0.72f -> R.color.alert_critical_rose
                    value >= 0.35f -> R.color.alert_warning_amber
                    else -> R.color.csi_soft_sky_mist
                }
            )
            barRect.set(left, top, left + barW, bottom)
            canvas.drawRoundRect(barRect, 8f, 8f, barPaint)
        }

        // 2. Draw breathing RPM curve
        if (breathingRpm.isNotEmpty()) {
            val minRpm = 10f
            val maxRpm = 30f
            val range = maxRpm - minRpm

            val xs = FloatArray(breathingRpm.size)
            val ys = FloatArray(breathingRpm.size)
            for (i in breathingRpm.indices) {
                xs[i] = padLeft + i * slotW + slotW / 2f
                val clamped = breathingRpm[i].coerceIn(minRpm, maxRpm)
                ys[i] = padTop + chartH * (1f - (clamped - minRpm) / range)
            }

            breathPath.reset()
            breathPath.moveTo(xs[0], ys[0])
            for (i in 1 until breathingRpm.size) {
                val midX = (xs[i - 1] + xs[i]) / 2f
                breathPath.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
            }
            canvas.drawPath(breathPath, breathLinePaint)

            for (i in breathingRpm.indices) {
                val r = if (i == breathingRpm.lastIndex) 8f else 5f
                canvas.drawCircle(xs[i], ys[i], r, dotPaint)
                canvas.drawCircle(xs[i], ys[i], r, dotStrokePaint)
            }
        }

        labelPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Bars: Motion Variance  •  Line: Breathing (RPM)", padLeft + chartW / 2f, height - 10f, labelPaint)
    }
}
