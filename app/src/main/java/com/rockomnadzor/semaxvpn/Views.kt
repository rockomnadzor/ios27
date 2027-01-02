package com.rockomnadzor.semaxvpn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Стеклянная карточка: полупрозрачная заливка и светлая кромка, ярче сверху слева. */
class Glass(private val radius: Float, private val stroke: Float, var glow: Int = 0) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    override fun draw(canvas: Canvas) {
        box.set(bounds)
        box.inset(stroke, stroke)
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(0x2EFFFFFF, 0x12FFFFFF, 0x1CFFFFFF), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, radius, radius, paint)
        if (glow != 0) {
            paint.shader = null
            paint.color = (glow and 0xFFFFFF) or 0x38000000
            canvas.drawRoundRect(box, radius, radius, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = Color.WHITE
        val edge = if (glow != 0) glow else 0xFFFFFFFF.toInt()
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(edge and 0x00FFFFFF or 0x88000000.toInt(), 0x18FFFFFF, edge and 0x00FFFFFF or 0x50000000),
            null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Тёмный фон с медленно плывущими цветными пятнами; при подключении они зеленеют. */
class Aurora(context: Context) : View(context) {
    private val paint = Paint()
    private var time = 0f
    private var last = 0L
    private var mix = 0f
    var connected = false

    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val step = if (last == 0L) 0f else min((now - last) / 1e9f, 0.1f)
        last = now
        time += step
        mix += ((if (connected) 1f else 0f) - mix) * min(1f, step * 2f)
        canvas.drawColor(0xFF07070F.toInt())
        val w = width.toFloat()
        val h = height.toFloat()
        spot(canvas, w * (0.2f + 0.15f * sin(time * 0.23f)), h * (0.18f + 0.06f * cos(time * 0.31f)), w * 0.9f,
            blend(0xFF5B3DF5.toInt(), 0xFF0FB981.toInt(), mix))
        spot(canvas, w * (0.85f + 0.12f * cos(time * 0.19f)), h * (0.42f + 0.08f * sin(time * 0.27f)), w * 0.8f,
            blend(0xFF1668E3.toInt(), 0xFF0E8FB0.toInt(), mix))
        spot(canvas, w * (0.35f + 0.2f * sin(time * 0.17f + 2f)), h * (0.85f + 0.05f * cos(time * 0.21f)), w,
            blend(0xFFB02E8C.toInt(), 0xFF2D5BD0.toInt(), mix))
        postInvalidateDelayed(40)
    }

    private fun spot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(x, y, radius, (color and 0xFFFFFF) or 0x6E000000, color and 0xFFFFFF,
            Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, radius, paint)
    }
}

/** Большая кнопка подключения. */
class PowerButton(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val turn = Matrix()
    private var angle = 0f
    private var glow = 0f
    var state = Tunnel.State.OFF
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = min(x, y) * 0.68f
        val goal = if (state == Tunnel.State.ON) 1f else 0f
        glow += (goal - glow) * 0.12f
        val accent = if (state == Tunnel.State.ON) 0xFF34E0A1.toInt() else 0xFF8B7BFF.toInt()

        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(x, y, r * 1.45f,
            intArrayOf((accent and 0xFFFFFF) or ((60 + 60 * glow).toInt() shl 24), accent and 0xFFFFFF),
            floatArrayOf(0.62f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r * 1.45f, paint)

        paint.shader = LinearGradient(x - r, y - r, x + r, y + r, 0x3AFFFFFF, 0x0CFFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * d
        paint.shader = LinearGradient(x - r, y - r, x + r, y + r,
            intArrayOf(0xB0FFFFFF.toInt(), 0x20FFFFFF, 0x70FFFFFF), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, paint)

        val ring = r + 10 * d
        box.set(x - ring, y - ring, x + ring, y + ring)
        paint.strokeWidth = 4 * d
        paint.strokeCap = Paint.Cap.ROUND
        if (state == Tunnel.State.STARTING) {
            angle = (angle + 6f) % 360f
            val sweep = SweepGradient(x, y, accent and 0xFFFFFF, accent)
            turn.setRotate(angle, x, y)
            sweep.setLocalMatrix(turn)
            paint.shader = sweep
            canvas.drawArc(box, angle, 300f, false, paint)
        } else {
            paint.shader = null
            paint.color = (accent and 0xFFFFFF) or ((50 + 205 * glow).toInt() shl 24)
            canvas.drawOval(box, paint)
        }

        paint.shader = null
        paint.color = if (state == Tunnel.State.ON) accent else -1
        paint.strokeWidth = 6 * d
        val icon = r * 0.34f
        box.set(x - icon, y - icon, x + icon, y + icon)
        canvas.drawArc(box, -60f, 300f, false, paint)
        canvas.drawLine(x, y - icon * 1.25f, x, y - icon * 0.25f, paint)
        if (state == Tunnel.State.STARTING || kotlin.math.abs(goal - glow) > 0.01f) postInvalidateOnAnimation()
    }
}
