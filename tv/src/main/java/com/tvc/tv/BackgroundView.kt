package com.tvc.tv
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

// Slowly shifting gradient with drifting lights
class BackgroundView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val w = width.toFloat(); val h = height.toFloat()
        paint.alpha = 255
        paint.shader = LinearGradient(0f, 0f, w, h,
            Color.HSVToColor(floatArrayOf(230f + 30f * sin(t / 5), 0.75f, 0.16f)),
            Color.HSVToColor(floatArrayOf(270f + 40f * sin(t / 7), 0.70f, 0.36f)), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.color = 0x1878A0FF
        for (i in 0 until 10) {
            val x = w * (0.5f + 0.48f * sin(t / (9 + i) + i * 1.7f))
            val y = h * (0.5f + 0.46f * sin(t / (7 + i) + i * 2.9f))
            canvas.drawCircle(x, y, h * (0.05f + 0.012f * i), paint)
        }
        postInvalidateDelayed(33)
    }
}
