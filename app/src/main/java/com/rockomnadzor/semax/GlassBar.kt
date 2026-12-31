package com.rockomnadzor.semax

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import kotlin.math.min

/**
 * Стекло под нижней панелью MAX. Лежит в том же контейнере прямо под панелью и рисует
 * то, что под ней: размытие с Android 12, преломление у кромки с Android 13.
 */
@SuppressLint("ViewConstructor")
class GlassBar(private val bar: View) : View(bar.context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val shape = Path()
    private var node: RenderNode? = null
    private var lens: RuntimeShader? = null
    private var original: Drawable? = null
    private var margins: IntArray? = null
    private var last = ""
    /** Пока рисуем то, что под нами, самих себя не трогаем. */
    private var recording = false

    private val scrolled = ViewTreeObserver.OnScrollChangedListener { invalidate() }
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        last = ""
        bar.invalidate()
        invalidate()
    }
    private val before = ViewTreeObserver.OnPreDrawListener {
        dress()
        val now = "${bar.left},${bar.top},${bar.width},${bar.height},${bar.translationY},${bar.alpha},${bar.visibility}"
        if (now != last) {
            last = now
            invalidate()
        }
        true
    }
    /** Смену вкладки прокрутка не сообщает, поэтому изредка перерисовываемся сами. */
    private val tick = object : Runnable {
        override fun run() {
            if (isShown) invalidate()
            postDelayed(this, 400)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(before)
        viewTreeObserver.addOnScrollChangedListener(scrolled)
        Prefs.store.registerOnSharedPreferenceChangeListener(changed)
        post(tick)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(before)
        viewTreeObserver.removeOnScrollChangedListener(scrolled)
        Prefs.store.unregisterOnSharedPreferenceChangeListener(changed)
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    /** Превращает панель в «плавающую» или возвращает как было. */
    private fun dress() {
        val params = bar.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val own = margins ?: intArrayOf(params.leftMargin, params.rightMargin, params.bottomMargin).also { margins = it }
        val on = Prefs.glass
        val side = if (on) (Prefs.number(Prefs.SIDE) * d).toInt() else 0
        val lift = if (on) (Prefs.number(Prefs.LIFT) * d).toInt() else 0
        if (params.leftMargin != own[0] + side || params.rightMargin != own[1] + side || params.bottomMargin != own[2] + lift) {
            params.leftMargin = own[0] + side
            params.rightMargin = own[1] + side
            params.bottomMargin = own[2] + lift
            bar.layoutParams = params
        }
        // MAX заново ставит фон при смене темы
        if (on && bar.background != null) {
            original = bar.background
            bar.background = null
        } else if (!on && bar.background == null) {
            original?.let { bar.background = it }
        }
    }

    private fun night() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES

    override fun onDraw(canvas: Canvas) {
        if (!Prefs.glass || recording || bar.visibility != VISIBLE || bar.alpha <= 0f || bar.width == 0) return
        rect.set(bar.left + bar.translationX, bar.top + bar.translationY,
            bar.right + bar.translationX, bar.bottom + bar.translationY - bar.paddingBottom)
        if (rect.height() <= 0f) return
        val radius = min(Prefs.number(Prefs.CORNER) * d, rect.height() / 2)
        val alpha = bar.alpha
        shape.reset()
        shape.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(shape)
        var blurred = false
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
            blurred = runCatching { backdrop(canvas, radius, alpha) }.isSuccess
        }
        val chosen = Prefs.tints[Prefs.tint].second
        val color = if (Prefs.tint != 0) chosen else if (night()) 0x1C1C22 else 0xFFFFFF
        // без размытия оттенок плотнее, чтобы значки читались
        val strength = Prefs.number(Prefs.TINT) / 100f + if (blurred) 0f else 0.5f
        paint.reset()
        paint.color = ((255 * min(strength, 0.97f) * alpha).toInt() shl 24) or color
        canvas.drawRect(rect, paint)
        canvas.restoreToCount(save)

        val glare = Prefs.number(Prefs.GLARE) / 100f * alpha
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * d
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(white(0.95f * glare), white(0.15f * glare), white(0.1f * glare), white(0.7f * glare)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        val inset = 0.6f * d
        canvas.drawRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
            radius, radius, paint)
    }

    private fun white(alpha: Float) = ((255 * alpha.coerceIn(0f, 1f)).toInt() shl 24) or 0xFFFFFF

    /** Записывает всё, что лежит под панелью, в отдельный узел и накладывает на него эффект. */
    @SuppressLint("NewApi")
    private fun backdrop(canvas: Canvas, radius: Float, alpha: Float) {
        val parent = parent as? ViewGroup ?: return
        val pad = (40 * d).toInt()
        val x = rect.left.toInt() - pad
        val y = rect.top.toInt() - pad
        val w = rect.width().toInt() + pad * 2
        val h = rect.height().toInt() + pad * 2
        val layer = node ?: RenderNode("semax").also { node = it }
        layer.setPosition(0, 0, w, h)
        val record = layer.beginRecording()
        recording = true
        try {
            record.drawColor(if (night()) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            record.translate(-x.toFloat(), -y.toFloat())
            for (i in 0 until parent.indexOfChild(this)) {
                val child = parent.getChildAt(i)
                if (child.visibility != VISIBLE || child === bar) continue
                val save = record.save()
                record.translate(child.left + child.translationX, child.top + child.translationY)
                child.draw(record)
                record.restoreToCount(save)
            }
        } finally {
            recording = false
            layer.endRecording()
        }
        val blur = Prefs.number(Prefs.BLUR) * d
        var effect: RenderEffect? =
            if (blur >= 1f) RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP) else null
        val bend = Prefs.number(Prefs.REFRACT) / 100f
        if (Build.VERSION.SDK_INT >= 33 && bend > 0f) {
            val shader = lens ?: RuntimeShader(LENS).also { lens = it }
            shader.setFloatUniform("origin", pad.toFloat(), pad.toFloat())
            shader.setFloatUniform("size", rect.width(), rect.height())
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("depth", min(rect.height() * 0.45f, 28f * d))
            shader.setFloatUniform("strength", bend)
            val refract = RenderEffect.createRuntimeShaderEffect(shader, "content")
            effect = effect?.let { RenderEffect.createChainEffect(refract, it) } ?: refract
        }
        layer.setRenderEffect(effect)
        layer.alpha = alpha
        canvas.translate(x.toFloat(), y.toFloat())
        canvas.drawRenderNode(layer)
        canvas.translate(-x.toFloat(), -y.toFloat())
    }

    private companion object {
        /** Преломление у кромки скруглённого прямоугольника с лёгким расслоением цветов. */
        const val LENS = """
            uniform shader content;
            uniform float2 origin;
            uniform float2 size;
            uniform float radius;
            uniform float depth;
            uniform float strength;

            float sdf(float2 p) {
                float2 q = abs(p) - size * 0.5 + radius;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            }

            half4 main(float2 p) {
                float2 c = p - origin - size * 0.5;
                float inside = max(-sdf(c), 0.0);
                if (inside >= depth) return content.eval(p);
                float2 n = float2(sdf(c + float2(1.0, 0.0)) - sdf(c - float2(1.0, 0.0)),
                                  sdf(c + float2(0.0, 1.0)) - sdf(c - float2(0.0, 1.0)));
                n = n / max(length(n), 0.001);
                float t = 1.0 - inside / depth;
                float2 pull = -n * t * t * depth * 0.9 * strength;
                half4 mid = content.eval(p + pull);
                return half4(content.eval(p + pull * 1.08).r, mid.g, content.eval(p + pull * 0.92).b, mid.a);
            }
        """
    }
}
