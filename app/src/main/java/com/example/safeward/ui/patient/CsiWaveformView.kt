package com.example.safeward.ui.patient

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.example.safeward.R
import java.util.Locale
import kotlin.math.max

/**
 * Custom Canvas view rendering the live Wi-Fi CSI Amplitude waveform
 * together with a dashed Fall Detection Threshold line.
 * Zero external dependencies so it runs smoothly offline and in real time.
 */
class CsiWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var samples: List<Float> = emptyList()
    private var fallThreshold: Float = 0.72f
    private var status: String = "NORMAL"

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.surface_warm_linen)
        strokeWidth = 2f
    }

    private val thresholdPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.alert_critical_rose)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val thresholdTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.alert_critical_rose)
        textSize = 26f
        isFakeBoldText = true
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted_slate)
        textSize = 26f
    }

    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.alert_critical_rose)
        style = Paint.Style.FILL
    }

    private val peakRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val wavePath = Path()
    private val fillPath = Path()

    fun setWaveData(newSamples: List<Float>, threshold: Float, csiStatus: String) {
        samples = newSamples
        fallThreshold = threshold.coerceIn(0.2f, 0.95f)
        status = csiStatus
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val padLeft = 72f
        val padRight = 24f
        val padTop = 36f
        val padBottom = 38f

        val chartW = width - padLeft - padRight
        val chartH = height - padTop - padBottom
        if (chartW <= 0f || chartH <= 0f) return

        val minVal = 0f
        val maxVal = 1.0f

        // Background grid lines at 0.0, 0.5, 1.0
        for (i in 0..2) {
            val fraction = i / 2f
            val y = padTop + chartH * fraction
            canvas.drawLine(padLeft, y, padLeft + chartW, y, gridPaint)

            val value = maxVal - (maxVal - minVal) * fraction
            labelPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(String.format(Locale.US, "%.1f", value), padLeft - 12f, y + 8f, labelPaint)
        }

        // Fall threshold dashed line
        val thresholdY = padTop + chartH * (1f - (fallThreshold - minVal) / (maxVal - minVal))
        canvas.drawLine(padLeft, thresholdY, padLeft + chartW, thresholdY, thresholdPaint)
        thresholdTextPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            "Fall Threshold (${String.format(Locale.US, "%.2f", fallThreshold)})",
            padLeft + 10f,
            max(padTop - 8f, thresholdY - 10f),
            thresholdTextPaint
        )

        if (samples.isEmpty()) {
            labelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("Waiting for CSI stream…", padLeft + chartW / 2f, padTop + chartH / 2f, labelPaint)
            return
        }

        val waveColor = ContextCompat.getColor(
            context,
            when (status) {
                "FALL_DETECTED" -> R.color.alert_critical_rose
                "MOVEMENT" -> R.color.text_soft_charcoal
                "OFFLINE" -> R.color.text_muted_slate
                else -> R.color.text_soft_charcoal
            }
        )

        val stepX = if (samples.size > 1) chartW / (samples.size - 1) else 0f
        val xs = FloatArray(samples.size)
        val ys = FloatArray(samples.size)
        for (i in samples.indices) {
            xs[i] = if (samples.size > 1) padLeft + i * stepX else padLeft + chartW / 2f
            val clamped = samples[i].coerceIn(minVal, maxVal)
            ys[i] = padTop + chartH * (1f - (clamped - minVal) / (maxVal - minVal))
        }

        wavePath.reset()
        fillPath.reset()
        wavePath.moveTo(xs[0], ys[0])
        fillPath.moveTo(xs[0], padTop + chartH)
        fillPath.lineTo(xs[0], ys[0])

        for (i in 1 until samples.size) {
            val midX = (xs[i - 1] + xs[i]) / 2f
            wavePath.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
            fillPath.cubicTo(midX, ys[i - 1], midX, ys[i], xs[i], ys[i])
        }

        fillPath.lineTo(xs.last(), padTop + chartH)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, padTop + chartH,
            Color.argb(80, Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)),
            Color.argb(8, Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)

        wavePaint.color = waveColor
        canvas.drawPath(wavePath, wavePaint)

        // Highlight any samples crossing the fall threshold
        for (i in samples.indices) {
            if (samples[i] >= fallThreshold) {
                canvas.drawCircle(xs[i], ys[i], 8f, peakPaint)
                canvas.drawCircle(xs[i], ys[i], 8f, peakRingPaint)
            }
        }

        labelPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("Time → (CSI Amplitude Normalized)", padLeft + chartW / 2f, height - 10f, labelPaint)
    }
}
