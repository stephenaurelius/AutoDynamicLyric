package com.dynamiclyrics

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/** Dark backdrop with slowly drifting, blurred colour blobs taken from the album art. */
class AuroraView(context: Context) : View(context) {
    private var from = AppState.DEFAULT_COLORS
    private var to = AppState.DEFAULT_COLORS
    private var mix = 1f
    private var phase = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eval = ArgbEvaluator()

    private val drift = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 24_000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    private val fade = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        addUpdateListener { mix = it.animatedValue as Float; invalidate() }
    }

    fun setColors(colors: IntArray) {
        from = current()
        to = colors
        fade.cancel()
        fade.start()
    }

    private fun current() = IntArray(3) { eval.evaluate(mix, from.getOrElse(it) { from[0] }, to.getOrElse(it) { to[0] }) as Int }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); drift.start() }
    override fun onDetachedFromWindow() { drift.cancel(); fade.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val c = current()
        val base = eval.evaluate(0.8f, c[0], Color.BLACK) as Int
        canvas.drawColor(eval.evaluate(0.7f, base, Color.BLACK) as Int)
        val radius = maxOf(w, h) * 0.75f
        for (i in 0 until 3) {
            val a = phase + i * 2.1f
            val cx = w * (0.5f + 0.4f * sin(a * (1 + i * 0.3f)))
            val cy = h * (0.5f + 0.4f * cos(a * (0.8f + i * 0.25f)))
            val col = c[i]
            paint.shader = RadialGradient(
                cx, cy, radius, Color.argb(190, Color.red(col), Color.green(col), Color.blue(col)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        paint.shader = null
    }
}
