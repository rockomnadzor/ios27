package com.rockomnadzor.ioslauncher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.annotation.TargetApi

/**
 * «Жидкое стекло»: под панелью видны обои — размытые, насыщенные и преломлённые у краёв,
 * по контуру идёт блик. На Android 13+ считается шейдером, на старых без преломления.
 */
class Glass(private val density: Float) {
    private var sharp: Bitmap? = null
    private var blurred: BitmapShader? = null
    private var key = ""
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lens = if (Build.VERSION.SDK_INT >= 33) Lens() else null

    /** Рисует наши обои на весь экран и готовит их размытую копию для стекла. */
    fun wallpaper(canvas: Canvas, index: Int, width: Int, height: Int) {
        val wanted = "$index:$width:$height"
        if (wanted != key) {
            key = wanted
            val full = render(Prefs.WALLPAPERS[index].colors, width, height)
            sharp = full
            var small = full
            for (step in 0 until 3) {
                small = Bitmap.createScaledBitmap(small, maxOf(1, small.width / 2), maxOf(1, small.height / 2), true)
            }
            val soft = Bitmap.createScaledBitmap(small, width / 4, height / 4, true)
            blurred = BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(width.toFloat() / soft.width, height.toFloat() / soft.height) })
            }
        }
        canvas.drawBitmap(sharp!!, 0f, 0f, null)
    }

    /** Системные обои прочитать нельзя, поэтому стекло над ними только подкрашенное. */
    fun forget() {
        key = ""
        sharp = null
        blurred = null
    }

    private fun render(colors: IntArray, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        p.shader = LinearGradient(0f, 0f, w * 0.7f, h.toFloat(), colors, null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        // яркие «капли», чтобы стеклу было что преломлять
        fun blob(x: Float, y: Float, r: Float, color: Int) {
            p.shader = RadialGradient(x * w, y * h, r * w,
                intArrayOf(color, color, color and 0x00FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x * w, y * h, r * w, p)
        }
        blob(0.92f, 0.12f, 0.50f, colors.last())
        blob(0.05f, 0.42f, 0.42f, colors[1])
        blob(0.80f, 0.66f, 0.38f, colors.first())
        blob(0.20f, 0.90f, 0.55f, colors.last())
        return bitmap
    }

    fun draw(canvas: Canvas, box: RectF, radius: Float, tint: Int) {
        val source = blurred
        val r = minOf(radius, box.width() / 2, box.height() / 2)
        paint.style = Paint.Style.FILL
        paint.colorFilter = null
        if (source != null && lens != null && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) {
            paint.color = -1
            paint.shader = lens.shader(source, box, r, tint, density)
            canvas.drawRoundRect(box, r, r, paint)
            paint.shader = null
            return
        }
        if (source != null) {
            paint.color = -1
            paint.shader = source
            paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.45f) })
            canvas.drawRoundRect(box, r, r, paint)
            paint.shader = null
            paint.colorFilter = null
        }
        paint.color = tint
        canvas.drawRoundRect(box, r, r, paint)
        // блик по краю
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f * density
        paint.color = -1
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(0xCCFFFFFF.toInt(), 0x1AFFFFFF, 0x80FFFFFF.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }
}

@TargetApi(33)
private class Lens {
    private val runtime = RuntimeShader(CODE)

    fun shader(image: BitmapShader, box: RectF, radius: Float, tint: Int, density: Float): Shader {
        image.filterMode = BitmapShader.FILTER_MODE_LINEAR
        runtime.setInputShader("image", image)
        runtime.setFloatUniform("origin", box.left, box.top)
        runtime.setFloatUniform("size", box.width(), box.height())
        runtime.setFloatUniform("radius", radius)
        runtime.setFloatUniform("bezel", minOf(22f * density, minOf(box.width(), box.height()) * 0.45f))
        runtime.setFloatUniform("px", density)
        runtime.setFloatUniform("tint", (tint shr 16 and 255) / 255f, (tint shr 8 and 255) / 255f,
            (tint and 255) / 255f, (tint ushr 24) / 255f)
        return runtime
    }

    private companion object {
        const val CODE = """
            uniform shader image;
            uniform float2 origin;
            uniform float2 size;
            uniform float radius;
            uniform float bezel;
            uniform float px;
            uniform float4 tint;

            float sdf(float2 p) {
                float2 q = abs(p) - size * 0.5 + radius;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            }

            half4 main(float2 p) {
                float2 c = p - origin - size * 0.5;
                float dist = sdf(c);
                float2 n = float2(sdf(c + float2(1.0, 0.0)) - sdf(c - float2(1.0, 0.0)),
                                  sdf(c + float2(0.0, 1.0)) - sdf(c - float2(0.0, 1.0)));
                n = n / max(length(n), 0.001);
                // 0 в середине стекла, 1 на самой кромке
                float edge = clamp(1.0 + dist / bezel, 0.0, 1.0);
                float2 bend = -n * edge * edge * bezel * 1.8;
                // цвета преломляются по-разному, у кромки появляется радужная кайма
                float3 col = float3(image.eval(p + bend * 1.25).r,
                                    image.eval(p + bend).g,
                                    image.eval(p + bend * 0.75).b);
                float grey = dot(col, float3(0.299, 0.587, 0.114));
                col = mix(float3(grey), col, 1.45);
                // молочная дымка и диагональный отсвет, чтобы панель читалась как стекло, а не заливка
                col = mix(col, float3(1.0), 0.07);
                float2 uv = c / size + 0.5;
                col += 0.13 * smoothstep(0.75, 0.0, uv.x + uv.y);
                col += 0.08 * smoothstep(1.35, 2.0, uv.x + uv.y);
                col = mix(col, tint.rgb, tint.a);
                float rim = smoothstep(-2.0 * px, 0.0, dist);
                float light = abs(dot(n, float2(-0.6, -0.8)));
                col += rim * (0.15 + 0.85 * light * light * light);
                col += edge * edge * edge * 0.16;
                col += 0.10 * clamp(-c.y / size.y, 0.0, 0.5);
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
    }
}
