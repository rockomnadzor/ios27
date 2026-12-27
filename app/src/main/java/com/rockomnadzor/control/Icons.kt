package com.rockomnadzor.control

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/** Собственные значки, нарисованные в квадрате 48×48 с центром в (0,0). */
object Icons {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val box = RectF()

    fun draw(canvas: Canvas, name: String, x: Float, y: Float, size: Float, color: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(size / 48f, size / 48f)
        paint.color = color
        shape(canvas, name)
        canvas.restore()
    }

    private fun fill() { paint.style = Paint.Style.FILL }
    private fun line(width: Float) { paint.style = Paint.Style.STROKE; paint.strokeWidth = width }

    private fun Canvas.poly(vararg p: Float) {
        val path = Path()
        path.moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        path.close()
        drawPath(path, paint)
    }

    private fun Canvas.arc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float) {
        box.set(cx - r, cy - r, cx + r, cy + r)
        drawArc(box, start, sweep, false, paint)
    }

    private fun Canvas.round(l: Float, t: Float, r: Float, b: Float, radius: Float) =
        drawRoundRect(l, t, r, b, radius, radius, paint)

    private fun shape(c: Canvas, name: String) {
        when (name) {
            "plane" -> {
                fill()
                c.poly(22f, -1f, 17f, -4f, 4f, -4f, -6f, -21f, -11f, -21f, -5f, -4f, -15f, -3f, -19f, -9f,
                    -22f, -9f, -19f, 0f, -22f, 9f, -19f, 9f, -15f, 3f, -5f, 4f, -11f, 21f, -6f, 21f, 4f, 4f,
                    17f, 4f, 22f, 1f)
            }
            "share" -> {
                line(3.2f)
                for (r in floatArrayOf(8f, 15f, 22f)) c.arc(0f, 0f, r, 130f, 280f)
                fill(); c.drawCircle(0f, 0f, 3.5f, paint)
            }
            "wifi" -> {
                line(5.5f)
                c.arc(0f, 14f, 30f, 228f, 84f)
                c.arc(0f, 14f, 19f, 228f, 84f)
                fill()
                val dot = Path().apply { moveTo(0f, 17f); lineTo(-8f, 8f); quadTo(0f, 2f, 8f, 8f); close() }
                c.drawPath(dot, paint)
            }
            "cell" -> {
                fill()
                for (i in 0..3) c.round(-20f + i * 11f, 8f - i * 8f, -13f + i * 11f, 18f, 2f)
            }
            "bluetooth" -> {
                line(4.5f)
                val p = Path().apply {
                    moveTo(-12f, -11f); lineTo(12f, 11f); lineTo(0f, 22f); lineTo(0f, -22f)
                    lineTo(12f, -11f); lineTo(-12f, 11f)
                }
                c.drawPath(p, paint)
            }
            "vpn" -> {
                line(4f)
                val p = Path().apply {
                    moveTo(0f, -20f); lineTo(17f, -13f); quadTo(17f, 12f, 0f, 21f); quadTo(-17f, 12f, -17f, -13f); close()
                }
                c.drawPath(p, paint)
                c.drawCircle(0f, -3f, 4f, paint); c.drawLine(0f, 1f, 0f, 9f, paint)
            }
            "hotspot" -> {
                line(4f)
                c.arc(0f, 0f, 10f, 135f, 270f); c.arc(0f, 0f, 19f, 135f, 270f)
                fill(); c.drawCircle(0f, 0f, 5f, paint)
            }
            "rotation" -> {
                line(4f)
                c.arc(0f, 0f, 21f, 25f, 320f)
                fill(); c.poly(13f, -1f, 26f, -1f, 20f, 9f)
                c.round(-9f, -1f, 9f, 12f, 3f)
                line(3.5f); c.arc(0f, -5f, 6f, 180f, 180f); c.drawLine(-6f, -5f, -6f, 0f, paint)
            }
            "mirror" -> {
                line(4f)
                val p = Path().apply { moveTo(-12f, 8f); lineTo(-21f, 8f); lineTo(-21f, -18f); lineTo(10f, -18f); lineTo(10f, -11f) }
                c.drawPath(p, paint)
                c.round(-10f, -7f, 22f, 18f, 5f)
            }
            "moon" -> {
                fill()
                val p = Path().apply {
                    moveTo(-3f, -20f)
                    cubicTo(-32f, -12f, -24f, 24f, 2f, 21f)
                    cubicTo(12f, 20f, 18f, 14f, 21f, 7f)
                    cubicTo(2f, 14f, -14f, -2f, -3f, -20f)
                }
                c.drawPath(p, paint)
            }
            "sun" -> {
                fill(); c.drawCircle(0f, 0f, 9f, paint)
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4
                    c.drawCircle((cos(a) * 18).toFloat(), (sin(a) * 18).toFloat(), 3f, paint)
                }
            }
            "speaker", "muted" -> {
                fill(); c.poly(-18f, -8f, -9f, -8f, 4f, -19f, 4f, 19f, -9f, 8f, -18f, 8f)
                if (name == "speaker") {
                    line(4f); c.arc(4f, 0f, 9f, -50f, 100f); c.arc(4f, 0f, 17f, -50f, 100f)
                } else {
                    line(4f); c.drawLine(-19f, -20f, 20f, 20f, paint)
                }
            }
            "prev", "next" -> {
                if (name == "prev") c.scale(-1f, 1f)
                fill(); c.poly(-20f, -12f, 0f, 0f, -20f, 12f); c.poly(0f, -12f, 20f, 0f, 0f, 12f)
            }
            "play" -> { fill(); c.poly(-14f, -20f, 20f, 0f, -14f, 20f) }
            "pause" -> { fill(); c.round(-14f, -18f, -4f, 18f, 3f); c.round(4f, -18f, 14f, 18f, 3f) }
            "output" -> {
                line(3.2f); c.arc(0f, -2f, 11f, 140f, 260f); c.arc(0f, -2f, 19f, 135f, 270f)
                fill(); c.poly(0f, 2f, 12f, 17f, -12f, 17f)
            }
            "torch" -> {
                fill(); c.round(-11f, -23f, 11f, -17f, 2f)
                c.poly(-11f, -14f, 11f, -14f, 11f, -9f, 7f, -2f, 7f, 23f, -7f, 23f, -7f, -2f, -11f, -9f)
                paint.color = 0x66000000; c.drawCircle(0f, 6f, 3.5f, paint)
            }
            "qr" -> {
                line(4f)
                for (s in 0..3) {
                    c.save(); c.rotate(s * 90f)
                    val p = Path().apply { moveTo(-23f, -12f); lineTo(-23f, -18f); quadTo(-23f, -23f, -18f, -23f); lineTo(-12f, -23f) }
                    c.drawPath(p, paint); c.restore()
                }
                line(3f)
                c.drawRect(-12f, -12f, -3f, -3f, paint); c.drawRect(3f, -12f, 12f, -3f, paint)
                c.drawRect(-12f, 3f, -3f, 12f, paint)
                fill(); c.drawRect(3f, 3f, 7f, 7f, paint); c.drawRect(9f, 9f, 13f, 13f, paint)
            }
            "battery" -> {
                line(4f); c.round(-24f, -12f, 19f, 12f, 7f)
                fill(); c.round(-18f, -6f, -7f, 6f, 2f); c.round(22f, -5f, 26f, 5f, 2f)
            }
            "record" -> {
                line(4.5f); c.drawCircle(0f, 0f, 21f, paint)
                fill(); c.drawCircle(0f, 0f, 10f, paint)
            }
            "contrast" -> {
                line(4.5f); c.drawCircle(0f, 0f, 21f, paint)
                fill(); box.set(-14f, -14f, 14f, 14f); c.drawArc(box, -90f, 180f, true, paint)
            }
            "shot" -> {
                line(4f); c.round(-22f, -14f, 22f, 18f, 8f)
                c.drawCircle(0f, 2f, 8f, paint); c.drawLine(-8f, -19f, 8f, -19f, paint)
            }
            "nfc" -> {
                line(4f)
                c.arc(-10f, 0f, 7f, -55f, 110f); c.arc(-10f, 0f, 16f, -55f, 110f); c.arc(-10f, 0f, 25f, -55f, 110f)
                fill(); c.drawCircle(-12f, 0f, 3.5f, paint)
            }
            "calc" -> {
                line(4f); c.round(-15f, -23f, 15f, 23f, 6f)
                fill(); c.round(-9f, -17f, 9f, -9f, 2f)
                for (i in -1..1) for (j in 0..2) c.drawCircle(i * 7.5f, -1f + j * 7.5f, 2.8f, paint)
            }
            "wifiOff" -> {
                shape(c, "wifi")
                line(4.5f); c.drawLine(-19f, -16f, 17f, 19f, paint)
            }
            "link", "linkOff" -> {
                line(4f)
                c.round(-23f, -10f, 5f, 8f, 9f)
                c.round(-5f, -6f, 23f, 12f, 9f)
                if (name == "linkOff") c.drawLine(-17f, -17f, 17f, 19f, paint)
            }
            "globe" -> {
                line(3.2f)
                c.drawCircle(0f, -6f, 16f, paint)
                box.set(-7f, -22f, 7f, 10f); c.drawOval(box, paint)
                c.drawLine(-16f, -6f, 16f, -6f, paint)
                c.drawLine(0f, 10f, 0f, 19f, paint); c.drawLine(-18f, 19f, 18f, 19f, paint)
                fill(); c.drawCircle(0f, 19f, 4.5f, paint)
            }
            "song" -> {
                line(4.2f)
                val heights = floatArrayOf(6f, 15f, 22f, 10f, 17f)
                heights.forEachIndexed { i, h -> c.drawLine(-21f + i * 7.5f, -h, -21f + i * 7.5f, h, paint) }
                c.drawCircle(15f, 9f, 8f, paint); c.drawLine(21f, 15f, 26f, 20f, paint)
            }
            "heart" -> {
                fill()
                val p = Path().apply {
                    moveTo(0f, 20f)
                    cubicTo(-34f, -2f, -18f, -30f, 0f, -12f)
                    cubicTo(18f, -30f, 34f, -2f, 0f, 20f)
                }
                c.drawPath(p, paint)
            }
            "note" -> {
                fill()
                c.drawCircle(-11f, 14f, 7f, paint); c.drawCircle(13f, 9f, 7f, paint)
                c.poly(-7.5f, -15f, 20f, -22f, 20f, -13f, -7.5f, -6f)
                line(3.5f); c.drawLine(-5.5f, -12f, -5.5f, 14f, paint); c.drawLine(18.5f, -18f, 18.5f, 9f, paint)
            }
            "antenna" -> {
                line(3.5f)
                c.arc(0f, -6f, 11f, 135f, 90f); c.arc(0f, -6f, 11f, -45f, 90f)
                c.arc(0f, -6f, 20f, 135f, 90f); c.arc(0f, -6f, 20f, -45f, 90f)
                c.drawLine(0f, -2f, 0f, 20f, paint)
                fill(); c.drawCircle(0f, -6f, 4f, paint)
            }
            "updown" -> {
                line(4f)
                val p = Path().apply { moveTo(-9f, -6f); lineTo(0f, -16f); lineTo(9f, -6f); moveTo(-9f, 6f); lineTo(0f, 16f); lineTo(9f, 6f) }
                c.drawPath(p, paint)
            }
            "timer" -> {
                line(4f); c.drawCircle(0f, 3f, 19f, paint)
                c.drawLine(0f, 3f, 0f, -8f, paint); c.drawLine(-7f, -23f, 7f, -23f, paint)
            }
            "night" -> {
                line(4f); c.arc(0f, 8f, 12f, 180f, 180f); c.drawLine(-22f, 8f, 22f, 8f, paint)
                c.drawLine(-13f, 16f, 13f, 16f, paint)
                c.drawLine(0f, -18f, 0f, -12f, paint); c.drawLine(-19f, -9f, -15f, -5f, paint)
                c.drawLine(19f, -9f, 15f, -5f, paint)
            }
            "memory" -> {
                line(4f); c.round(-14f, -14f, 14f, 14f, 4f)
                for (i in -1..1) {
                    c.drawLine(i * 8f, -22f, i * 8f, -15f, paint); c.drawLine(i * 8f, 15f, i * 8f, 22f, paint)
                    c.drawLine(-22f, i * 8f, -15f, i * 8f, paint); c.drawLine(15f, i * 8f, 22f, i * 8f, paint)
                }
                fill(); c.round(-6f, -6f, 6f, 6f, 2f)
            }
            "lock" -> {
                line(4.5f); c.arc(0f, -7f, 10f, 180f, 180f)
                c.drawLine(-10f, -7f, -10f, 0f, paint); c.drawLine(10f, -7f, 10f, 0f, paint)
                fill(); c.round(-17f, -2f, 17f, 22f, 6f)
            }
            "gear" -> {
                line(5f); c.drawCircle(0f, 0f, 13f, paint)
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4
                    c.drawLine((cos(a) * 15).toFloat(), (sin(a) * 15).toFloat(),
                        (cos(a) * 21).toFloat(), (sin(a) * 21).toFloat(), paint)
                }
            }
        }
    }
}
