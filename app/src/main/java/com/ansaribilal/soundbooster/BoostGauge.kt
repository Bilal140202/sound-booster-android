package com.ansaribilal.soundbooster

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/** The one big readout: how much the boost is lifting the output right now. */
class BoostGauge @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()

    private var gain = Settings.DEFAULT_GAIN_DB
    private var maxGain = BoostEngine.MAX_GAIN_DB
    private var active = false

    private val startAngle = 135f
    private val totalSweep = 270f

    private val trackColor = resolve(com.google.android.material.R.attr.colorSurfaceVariant, 0xFF2A3230.toInt())
    private val progressStart = resolve(com.google.android.material.R.attr.colorPrimary, 0xFF4ED8B4.toInt())
    private val progressEnd = resolve(com.google.android.material.R.attr.colorTertiary, 0xFF8FD8FF.toInt())
    private val valueColor = resolve(com.google.android.material.R.attr.colorOnSurface, 0xFFE6EDEA.toInt())
    private val labelColor = resolve(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF9FA9A5.toInt())

    init {
        trackPaint.style = Paint.Style.STROKE
        trackPaint.strokeCap = Paint.Cap.ROUND
        trackPaint.color = trackColor
        progressPaint.style = Paint.Style.STROKE
        progressPaint.strokeCap = Paint.Cap.ROUND
        valuePaint.textAlign = Paint.Align.CENTER
        valuePaint.color = valueColor
        valuePaint.typeface = Typeface.DEFAULT_BOLD
        labelPaint.textAlign = Paint.Align.CENTER
        labelPaint.color = labelColor
    }

    fun setGain(gainDb: Int, max: Int, isActive: Boolean) {
        gain = gainDb
        maxGain = if (max > 0) max else BoostEngine.MAX_GAIN_DB
        active = isActive
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.09f
        val radius = size / 2f - stroke * 0.9f
        val cx = width / 2f
        val cy = height / 2f
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius)

        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke
        canvas.drawArc(arc, startAngle, totalSweep, false, trackPaint)

        if (active) {
            progressPaint.shader = LinearGradient(
                arc.left, arc.top, arc.right, arc.bottom,
                progressStart, progressEnd, Shader.TileMode.CLAMP
            )
            val sweep = totalSweep * (gain.toFloat() / maxGain.toFloat()).coerceIn(0f, 1f)
            if (sweep > 0f) {
                canvas.drawArc(arc, startAngle, sweep, false, progressPaint)
            }
        }

        valuePaint.textSize = size * 0.28f
        val valueText = if (active) "+" + gain else "0"
        canvas.drawText(valueText, cx, cy + valuePaint.textSize * 0.18f, valuePaint)

        labelPaint.textSize = size * 0.075f
        val label = if (active) "dB BOOST" else "OFF"
        canvas.drawText(label, cx, cy + valuePaint.textSize * 0.78f, labelPaint)
    }

    private fun resolve(attr: Int, fallback: Int): Int {
        return try {
            MaterialColors.getColor(this, attr)
        } catch (t: Throwable) {
            fallback
        }
    }
}
