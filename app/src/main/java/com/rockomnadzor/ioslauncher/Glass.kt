package com.rockomnadzor.ioslauncher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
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
    private var clear: BitmapShader? = null
    private var soft: BitmapShader? = null
    private var key = ""
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lens = if (Build.VERSION.SDK_INT >= 33) Lens() else null
    private val box2 = RectF()

    /** Рисует наши обои на весь экран и готовит мягкую копию для середины стекла. */
    fun wallpaper(canvas: Canvas, index: Int, width: Int, height: Int) {
        val wanted = "$index:$width:$height"
        if (wanted != key) {
            key = wanted
            val full = Scenery.render(index, width, height)
            sharp = full
            var small = full
            for (step in 0 until 3) {
                small = Bitmap.createScaledBitmap(small, maxOf(1, small.width / 2), maxOf(1, small.height / 2), true)
            }
            val frosted = Bitmap.createScaledBitmap(small, width / 4, height / 4, true)
            clear = BitmapShader(full, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
            soft = BitmapShader(frosted, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(width.toFloat() / frosted.width, height.toFloat() / frosted.height)
                })
            }
        }
        canvas.drawBitmap(sharp!!, 0f, 0f, null)
    }

    /** Системные обои прочитать нельзя, поэтому стекло над ними только подкрашенное. */
    fun forget() {
        key = ""
        sharp = null
        clear = null
        soft = null
    }

    fun draw(canvas: Canvas, box: RectF, radius: Float, tint: Int) {
        val frosted = soft
        val crisp = clear
        val r = minOf(radius, box.width() / 2, box.height() / 2)
        paint.style = Paint.Style.FILL
        paint.shader = null
        // мягкая тень отрывает пластину от обоев
        for (i in 3 downTo 1) {
            box2.set(box)
            box2.inset(-i * 1.6f * density, -i * 1.6f * density)
            box2.offset(0f, 3f * density)
            paint.color = 0x0B000000
            canvas.drawRoundRect(box2, r + i * 1.6f * density, r + i * 1.6f * density, paint)
        }
        if (frosted != null && crisp != null && lens != null && Build.VERSION.SDK_INT >= 33 &&
            canvas.isHardwareAccelerated
        ) {
            paint.color = -1
            paint.shader = lens.shader(crisp, frosted, box, r, tint, density)
            canvas.drawRoundRect(box, r, r, paint)
            paint.shader = null
            return
        }
        if (frosted != null) {
            paint.color = -1
            paint.shader = frosted
            canvas.drawRoundRect(box, r, r, paint)
            paint.shader = null
        }
        paint.color = tint
        canvas.drawRoundRect(box, r, r, paint)
        // блик по краю
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * density
        paint.color = -1
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(0xD9FFFFFF.toInt(), 0x22FFFFFF, 0x99FFFFFF.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }
}

@TargetApi(33)
private class Lens {
    private val runtime = RuntimeShader(CODE)

    fun shader(
        crisp: BitmapShader, frosted: BitmapShader, box: RectF, radius: Float, tint: Int, density: Float,
    ): Shader {
        crisp.filterMode = BitmapShader.FILTER_MODE_LINEAR
        frosted.filterMode = BitmapShader.FILTER_MODE_LINEAR
        runtime.setInputShader("crisp", crisp)
        runtime.setInputShader("frosted", frosted)
        runtime.setFloatUniform("origin", box.left, box.top)
        runtime.setFloatUniform("size", box.width(), box.height())
        runtime.setFloatUniform("radius", radius)
        runtime.setFloatUniform("bezel", minOf(26f * density, minOf(box.width(), box.height()) * 0.42f))
        runtime.setFloatUniform("px", density)
        runtime.setFloatUniform("tint", (tint shr 16 and 255) / 255f, (tint shr 8 and 255) / 255f,
            (tint and 255) / 255f, (tint ushr 24) / 255f)
        return runtime
    }

    private companion object {
        const val CODE = """
            uniform shader crisp;
            uniform shader frosted;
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
                float curve = 1.0 - sqrt(max(1.0 - edge * edge, 0.0));
                // толстая кромка тянет картинку изнутри наружу, как настоящая линза
                float2 bend = -n * curve * bezel * 2.4;
                // середина чуть увеличивает то, что под ней
                float2 q = p - c * 0.04 + bend;
                float2 split = -n * curve * 5.0 * px;
                float3 sharp = float3(crisp.eval(q + split).r, crisp.eval(q).g, crisp.eval(q - split).b);
                float3 soft = frosted.eval(q).rgb;
                // в середине стекло слегка матовое, у кромки чистое: там видны изогнутые линии
                float3 col = mix(soft, sharp, clamp(0.25 + edge * 1.2, 0.0, 1.0));
                float grey = dot(col, float3(0.299, 0.587, 0.114));
                col = mix(float3(grey), col, 1.15);
                col = mix(col, float3(1.0), 0.09);
                col = mix(col, tint.rgb, tint.a);
                float2 light = normalize(float2(-0.55, -0.83));
                float facing = abs(dot(n, light));
                // тонкий яркий контур и широкий отсвет внутри кромки
                float rim = smoothstep(-1.6 * px, -0.2 * px, dist);
                col += rim * (0.18 + 0.75 * pow(facing, 4.0));
                col += smoothstep(-7.0 * px, 0.0, dist) * pow(facing, 3.0) * 0.16;
                col -= smoothstep(-9.0 * px, -2.0 * px, dist) * (1.0 - facing) * 0.05;
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
    }
}
