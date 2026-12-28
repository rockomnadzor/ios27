package com.rockomnadzor.volume

import android.annotation.TargetApi
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader

/**
 * Жидкое стекло. Профиль кромки, преломление (коэффициент 1.5), расслоение цветов и блики
 * перенесены из библиотеки Glisse (MIT, © 2026 Kelvin Zhang, github.com/0kzh/glisse).
 */
@TargetApi(33)
class Lens(glass: Glass, private val blurred: Boolean = false) {
    private lateinit var crisp: BitmapShader
    private lateinit var frosted: BitmapShader
    private var scale = 1f
    private val runtime = RuntimeShader(CODE)
    private val matrix = Matrix()

    init {
        update(glass)
    }

    /** Подставляет свежий снимок того, что под ползунком. */
    fun update(glass: Glass) {
        crisp = BitmapShader(if (blurred) glass.soft else glass.sharp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        frosted = BitmapShader(glass.soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        scale = glass.sharp.width.toFloat() / glass.soft.width
        crisp.filterMode = BitmapShader.FILTER_MODE_LINEAR
        frosted.filterMode = BitmapShader.FILTER_MODE_LINEAR
    }

    /**
     * [left], [top] — где вид стоит на экране. [frost] 0..1 — насколько матовая середина:
     * 0 чистое стекло, 1 полностью размытое.
     */
    fun shader(box: RectF, radius: Float, left: Int, top: Int, frost: Float, shade: Float, density: Float): Shader {
        matrix.setScale(scale, scale)
        matrix.postTranslate(-left.toFloat(), -top.toFloat())
        frosted.setLocalMatrix(matrix)
        if (!blurred) matrix.setTranslate(-left.toFloat(), -top.toFloat())
        crisp.setLocalMatrix(matrix)
        runtime.setInputShader("crisp", crisp)
        runtime.setInputShader("frosted", frosted)
        runtime.setFloatUniform("origin", box.left, box.top)
        runtime.setFloatUniform("size", box.width(), box.height())
        runtime.setFloatUniform("radius", radius)
        // ширина изгибающейся кромки: 0.3 меньшей стороны, не больше 36dp
        runtime.setFloatUniform("depth", minOf(minOf(box.width(), box.height()) * 0.42f, 36f * density))
        runtime.setFloatUniform("px", density)
        runtime.setFloatUniform("frost", frost)
        runtime.setFloatUniform("shade", shade)
        return runtime
    }

    private companion object {
        const val CODE = """
            uniform shader crisp;
            uniform shader frosted;
            uniform float2 origin;
            uniform float2 size;
            uniform float radius;
            uniform float depth;
            uniform float px;
            uniform float frost;
            uniform float shade;

            float sdf(float2 p) {
                float2 q = abs(p) - size * 0.5 + radius;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            }

            // насколько луч смещается на расстоянии t от кромки (0 — край, 1 — конец фаски)
            float bend(float t) {
                t = max(t, 0.004);
                float u = 1.0 - t;
                float surface = pow(1.0 - u * u * u * u, 0.25);
                float incident = atan(u * u * u / (surface * surface * surface));
                float refracted = asin(sin(incident) / 1.5);
                return tan(incident - refracted) * (0.6 + surface);
            }

            half4 main(float2 p) {
                float2 c = p - origin - size * 0.5;
                float dist = sdf(c);
                float2 n = float2(sdf(c + float2(1.0, 0.0)) - sdf(c - float2(1.0, 0.0)),
                                  sdf(c + float2(0.0, 1.0)) - sdf(c - float2(0.0, 1.0)));
                n = n / max(length(n), 0.001);
                float inside = max(-dist, 0.0);
                float shift = inside < depth ? bend(inside / depth) * depth * 1.5 : 0.0;
                float2 pull = -n * shift;
                // красный гнётся чуть сильнее синего
                float3 clear = float3(crisp.eval(p + pull * 1.07).r, crisp.eval(p + pull).g,
                                      crisp.eval(p + pull * 0.93).b);
                float3 milk = frosted.eval(p + pull).rgb;
                float3 col = mix(clear, milk, frost * smoothstep(0.0, depth, inside));
                float grey = dot(col, float3(0.299, 0.587, 0.114));
                col = mix(float3(grey), col, 1.5);
                col = col * (1.0 - shade) + 0.11;
                // мягкий отсвет сверху, чтобы капсула читалась и на чёрных обоях
                float down = clamp((p.y - origin.y) / size.y, 0.0, 1.0);
                col += 0.09 * (1.0 - smoothstep(0.0, 0.45, down));
                // блики: три тонкие полоски у края, ярче по диагонали сверху слева и снизу справа
                float light = -(n.x + n.y) * 0.7071;
                float glint = pow(max(light, 0.0), 3.0);
                float back = pow(max(-light, 0.0), 3.0);
                float d = inside / px;
                float band = exp(-pow((d - 0.35) / 0.45, 2.0)) + 0.35 * exp(-pow((d - 1.4) / 0.5, 2.0));
                col += band * (0.3 + 0.75 * glint + 0.5 * back);
                col += (1.0 - smoothstep(0.0, depth, inside)) * (glint + back * 0.5) * 0.16 + (1.0 - smoothstep(0.0, depth * 0.6, inside)) * 0.06;
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
    }
}
