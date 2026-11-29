package com.example.safeward.ui.dashboard

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.example.safeward.R
import kotlin.math.sin

/**
 * Animated dual-wave Wi-Fi CSI signal visualizer (converted from Mohammad Jalboush's HTML prototype).
 * Amplitude and oscillation speed respond live to the selected room's CSI state.
 */
class CsiWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phase = 0f
    private var targetAmplitude = 10f
    private var currentAmplitude = 10f
    private var speed = 0.055f
    private var lastFrameMs = 0L

    private val primaryPath = Path()
    private val secondaryPath = Path()

    private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.text_soft_charcoal)
        alpha = 140
    }

    private val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.bg_cloud_cream)
        alpha = 230
    }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = System.currentTimeMillis()
            val dt = if (lastFrameMs == 0L) 16f else (now - lastFrameMs).coerceIn(4L, 50L).toFloat()
            lastFrameMs = now
            val scale = dt / 16f
            phase += speed * scale
            currentAmplitude += (targetAmplitude - currentAmplitude) * 0.12f * scale
            invalidate()
        }
    }

    fun setCsiStatus(status: String) {
        when (status.uppercase()) {
            "FALL_DETECTED" -> {
                targetAmplitude = 36f
                speed = 0.18f
            }
            "MOVEMENT" -> {
                targetAmplitude = 24f
                speed = 0.10f
            }
            "OFFLINE" -> {
                targetAmplitude = 2f
                speed = 0.015f
            }
            else -> {
                targetAmplitude = 10f
                speed = 0.045f
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = 0L
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val midY = h / 2f
        val ampScale = (h / 100f).coerceAtLeast(0.5f)
        val amp = currentAmplitude * ampScale

        primaryPath.reset()
        secondaryPath.reset()

        val step = 8f
        var x = 0f
        var first = true
        while (x <= w) {
            val normX = (x / w) * 400f
            val y1 = midY + sin(normX / 34f + phase) * amp * sin(normX / 120f + 1f)
            val y2 = midY + sin(normX / 28f + phase * 1.3f + 1f) * (amp * 0.7f) * sin(normX / 100f + 2f)

            if (first) {
                primaryPath.moveTo(x, y1)
                secondaryPath.moveTo(x, y2)
                first = false
            } else {
                primaryPath.lineTo(x, y1)
                secondaryPath.lineTo(x, y2)
            }
            x += step
        }

        canvas.drawPath(primaryPath, primaryPaint)
        canvas.drawPath(secondaryPath, secondaryPaint)
    }
}
