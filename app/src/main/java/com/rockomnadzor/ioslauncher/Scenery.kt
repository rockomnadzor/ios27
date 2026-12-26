package com.rockomnadzor.ioslauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader

/** Обои: крупные плавные волны с чёткими краями, чтобы сквозь стекло было что преломлять. */
object Scenery {
    fun render(index: Int, w: Int, h: Int): Bitmap {
        val colors = Prefs.WALLPAPERS[index].colors
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        // каждая волна: начало, два изгиба и конец в долях экрана, два цвета заливки
        fun wave(p: FloatArray, from: Int, to: Int) {
            val edge = Path().apply {
                moveTo(-0.1f * w, p[0] * h)
                cubicTo(0.28f * w, p[1] * h, 0.66f * w, p[2] * h, 1.1f * w, p[3] * h)
            }
            val body = Path(edge).apply {
                lineTo(1.1f * w, h * 1.1f)
                lineTo(-0.1f * w, h * 1.1f)
                close()
            }
            val top = minOf(p[0], p[1], p[2], p[3]) * h
            paint.style = Paint.Style.FILL
            paint.color = -1
            paint.shader = LinearGradient(0f, top, w * 0.55f, top + h * 0.36f, from, to, Shader.TileMode.CLAMP)
            canvas.drawPath(body, paint)
            // светлая кромка волны с мягким отсветом под ней
            paint.style = Paint.Style.STROKE
            paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
                intArrayOf(0x10FFFFFF, 0xE6FFFFFF.toInt(), 0x30FFFFFF), null, Shader.TileMode.CLAMP)
            paint.strokeWidth = w * 0.022f
            paint.alpha = 50
            canvas.drawPath(edge, paint)
            paint.alpha = 255
            paint.strokeWidth = w * 0.004f
            canvas.drawPath(edge, paint)
            paint.style = Paint.Style.FILL
        }
        wave(floatArrayOf(0.30f, 0.02f, 0.34f, 0.10f), colors[2], colors[1])
        wave(floatArrayOf(0.40f, 0.52f, 0.14f, 0.31f), colors[3], colors[0])
        wave(floatArrayOf(0.54f, 0.34f, 0.72f, 0.48f), colors[2], colors[1])
        wave(floatArrayOf(0.74f, 0.88f, 0.52f, 0.66f), colors[3], colors[1])
        wave(floatArrayOf(0.88f, 0.72f, 0.96f, 0.82f), colors[2], colors[0])

        paint.shader = RadialGradient(w * 0.85f, h * 0.06f, w * 0.7f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return bitmap
    }
}
