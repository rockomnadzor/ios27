package com.rockomnadzor.ioslauncher

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import kotlin.math.cos
import kotlin.math.sin

/** Собственные значки для стандартных приложений: яркий градиент и белый символ. */
object IconArt {
    enum class Kind(val top: Long, val bottom: Long) {
        PHONE(0xFF6BFF8A, 0xFF00B83A), MESSAGES(0xFF7CFF6B, 0xFF00C24A), CAMERA(0xFF7D8597, 0xFF262B36),
        SETTINGS(0xFF9AA6BC, 0xFF3D465A), CLOCK(0xFF2B2F3A, 0xFF000000), CALENDAR(0xFFFFFFFF, 0xFFE8ECF5),
        GALLERY(0xFFFFC23D, 0xFFFF3D7F), CONTACTS(0xFFB9C0D0, 0xFF6B7388), CALCULATOR(0xFF4A4F5E, 0xFF12141A),
        FILES(0xFF52D5FF, 0xFF0066F5), MUSIC(0xFFFF6B8B, 0xFFF5004F), BROWSER(0xFF3FD0FF, 0xFF4A37F0),
    }

    /** Какому пакету какой значок: спрашиваем у системы, кто отвечает за каждое действие. */
    fun roles(context: Context): Map<String, Kind> {
        fun main(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)
        val wanted = listOf(
            Kind.PHONE to Intent(Intent.ACTION_DIAL),
            Kind.MESSAGES to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Kind.CAMERA to Intent("android.media.action.STILL_IMAGE_CAMERA"),
            Kind.SETTINGS to Intent(Settings.ACTION_SETTINGS),
            Kind.CLOCK to Intent(AlarmClock.ACTION_SHOW_ALARMS),
            Kind.CALENDAR to main(Intent.CATEGORY_APP_CALENDAR),
            Kind.GALLERY to main(Intent.CATEGORY_APP_GALLERY),
            Kind.CONTACTS to main(Intent.CATEGORY_APP_CONTACTS),
            Kind.CALCULATOR to main(Intent.CATEGORY_APP_CALCULATOR),
            Kind.MUSIC to main(Intent.CATEGORY_APP_MUSIC),
            Kind.BROWSER to Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")),
        )
        val result = HashMap<String, Kind>()
        for ((kind, intent) in wanted) {
            val info = context.packageManager.resolveActivity(intent.selector ?: intent, 0)?.activityInfo ?: continue
            // Chrome и другие фирменные браузеры оставляем со своим значком
            if (kind == Kind.BROWSER && info.packageName != "com.android.browser") continue
            if (info.packageName != "android") result.putIfAbsent(info.packageName, kind)
        }
        return result
    }

    /** По названию пакета, если система не подсказала. */
    fun guess(packageName: String): Kind? = when {
        packageName.contains("documentsui") || packageName.contains("filemanager") ||
            packageName.endsWith(".files") || packageName.endsWith(".nbu.files") -> Kind.FILES
        packageName.contains("calculator") -> Kind.CALCULATOR
        packageName.contains("deskclock") -> Kind.CLOCK
        packageName.endsWith(".contacts") -> Kind.CONTACTS
        else -> null
    }

    fun draw(canvas: Canvas, kind: Kind, size: Float) {
        val u = size / 100f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, size, kind.top.toInt(), kind.bottom.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, size, size, p)
        p.shader = null
        p.color = -1
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.setShadowLayer(3 * u, 0f, 2 * u, 0x40000000)

        fun box(l: Float, t: Float, r: Float, b: Float) = RectF(l * u, t * u, r * u, b * u)
        fun round(l: Float, t: Float, r: Float, b: Float, radius: Float) =
            canvas.drawRoundRect(box(l, t, r, b), radius * u, radius * u, p)
        fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x * u, y * u, r * u, p)
        fun line(x: Float, y: Float, x2: Float, y2: Float, w: Float) {
            p.strokeWidth = w * u
            canvas.drawLine(x * u, y * u, x2 * u, y2 * u, p)
        }
        fun stroke(w: Float, block: () -> Unit) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = w * u
            block()
            p.style = Paint.Style.FILL
        }
        fun shape(vararg v: Float) {
            val path = Path()
            path.moveTo(v[0] * u, v[1] * u)
            for (i in 2 until v.size step 2) path.lineTo(v[i] * u, v[i + 1] * u)
            path.close()
            canvas.drawPath(path, p)
        }

        when (kind) {
            Kind.PHONE -> {
                // трубка: дуга с двумя наушниками
                canvas.save()
                canvas.rotate(-45f, 50 * u, 50 * u)
                stroke(11f) { canvas.drawArc(box(24f, 36f, 76f, 88f), 215f, 110f, false, p) }
                round(19f, 40f, 37f, 57f, 7f)
                round(63f, 40f, 81f, 57f, 7f)
                canvas.restore()
            }
            Kind.MESSAGES -> {
                canvas.drawOval(box(18f, 22f, 82f, 72f), p)
                shape(28f, 62f, 22f, 80f, 44f, 70f)
            }
            Kind.CAMERA -> {
                round(16f, 32f, 84f, 76f, 10f)
                round(36f, 23f, 64f, 40f, 6f)
                p.clearShadowLayer()
                p.color = 0xFF1B1F2A.toInt()
                circle(50f, 54f, 16f)
                p.color = 0xFF5AB8FF.toInt()
                circle(50f, 54f, 10f)
                p.color = -1
                circle(45f, 49f, 3f)
                p.color = 0xFFFFD60A.toInt()
                circle(74f, 41f, 3.5f)
            }
            Kind.SETTINGS -> {
                // три ползунка
                listOf(30f to 64f, 50f to 36f, 70f to 58f).forEach { (y, x) ->
                    line(20f, y, 80f, y, 6f)
                    circle(x, y, 9f)
                }
            }
            Kind.CLOCK -> {
                circle(50f, 50f, 36f)
                p.clearShadowLayer()
                p.color = 0xFF111111.toInt()
                for (i in 0 until 12) {
                    val a = Math.PI * i / 6
                    circle(50 + 29 * cos(a).toFloat(), 50 + 29 * sin(a).toFloat(), 2f)
                }
                line(50f, 50f, 50f, 28f, 4f)
                line(50f, 50f, 66f, 58f, 5f)
                p.color = 0xFFFF9F0A.toInt()
                line(50f, 50f, 34f, 68f, 2f)
                circle(50f, 50f, 3.5f)
            }
            Kind.CALENDAR -> {
                val now = java.util.Calendar.getInstance()
                p.clearShadowLayer()
                p.textAlign = Paint.Align.CENTER
                p.isFakeBoldText = true
                p.color = 0xFFFF3B30.toInt()
                p.textSize = 19 * u
                canvas.drawText(java.text.SimpleDateFormat("EE", java.util.Locale("ru")).format(now.time).uppercase(),
                    50 * u, 30 * u, p)
                p.isFakeBoldText = false
                p.color = 0xFF111111.toInt()
                p.textSize = 56 * u
                canvas.drawText(now.get(java.util.Calendar.DAY_OF_MONTH).toString(), 50 * u, 80 * u, p)
            }
            Kind.GALLERY -> {
                circle(67f, 33f, 10f)
                shape(14f, 76f, 38f, 40f, 62f, 76f)
                shape(44f, 76f, 65f, 52f, 86f, 76f)
            }
            Kind.CONTACTS -> {
                circle(50f, 37f, 17f)
                canvas.drawArc(box(20f, 58f, 80f, 112f), 180f, 180f, true, p)
            }
            Kind.CALCULATOR -> {
                round(22f, 18f, 78f, 34f, 6f)
                p.clearShadowLayer()
                for (row in 0 until 3) for (col in 0 until 3) {
                    p.color = if (col == 2) 0xFFFF9F0A.toInt() else -1
                    circle(29f + col * 21f, 48f + row * 16f, 6.5f)
                }
            }
            Kind.FILES -> {
                round(16f, 26f, 48f, 44f, 6f)
                round(16f, 34f, 84f, 76f, 9f)
            }
            Kind.MUSIC -> {
                circle(33f, 70f, 11f)
                circle(68f, 62f, 11f)
                line(42f, 70f, 42f, 30f, 6f)
                line(77f, 62f, 77f, 22f, 6f)
                shape(39f, 27f, 80f, 18f, 80f, 31f, 39f, 40f)
            }
            Kind.BROWSER -> stroke(5f) {
                circle(50f, 50f, 33f)
                canvas.drawOval(box(35f, 17f, 65f, 83f), p)
                canvas.drawLine(17 * u, 50 * u, 83 * u, 50 * u, p)
            }
        }
    }

    /** Стеклянная отделка любого значка: блик сверху и светящаяся кромка. */
    fun gloss(canvas: Canvas, shape: Path, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.save()
        canvas.clipPath(shape)
        p.shader = LinearGradient(0f, 0f, 0f, size * 0.55f, 0x73FFFFFF, 0x0DFFFFFF, Shader.TileMode.CLAMP)
        canvas.drawOval(RectF(-size * 0.25f, -size * 0.45f, size * 1.25f, size * 0.48f), p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.055f
        p.shader = LinearGradient(0f, 0f, size, size,
            intArrayOf(0xF2FFFFFF.toInt(), 0x14FFFFFF, 0x14FFFFFF, 0xA6FFFFFF.toInt()),
            floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(shape, p)
        canvas.restore()
    }
}
