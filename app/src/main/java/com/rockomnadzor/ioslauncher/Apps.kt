package com.rockomnadzor.ioslauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.cos
import kotlin.math.sin

class AppInfo(val id: String, val label: String, val icon: Bitmap, val category: String) {
    val component: ComponentName get() = ComponentName.unflattenFromString(id)!!
    val packageName get() = id.substringBefore('/')
}

object Apps {
    /** Все приложения с ярлыком, по алфавиту. Долгая операция, вызывать не в главном потоке. */
    fun load(context: Context, iconSize: Int, ownIcons: Boolean, glass: Boolean): List<AppInfo> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val roles = if (ownIcons) IconArt.roles(context) else emptyMap()
        return pm.queryIntentActivities(main, 0).map {
            val info = it.activityInfo
            AppInfo(
                ComponentName(info.packageName, info.name).flattenToString(),
                it.loadLabel(pm).toString(),
                squircle(
                    it.loadIcon(pm), iconSize,
                    // свои настройки лаунчера остаются со своим значком
                    if (ownIcons && info.packageName != context.packageName) {
                        roles[info.packageName] ?: IconArt.guess(info.packageName)
                    } else null,
                    glass,
                ),
                category(info.applicationInfo),
            )
        }.sortedBy { it.label.lowercase() }
    }

    private fun category(info: ApplicationInfo): String {
        val value = if (Build.VERSION.SDK_INT >= 26) info.category else -1
        return when (value) {
            0 -> "Игры"
            1, 2, 3 -> "Медиа"
            4 -> "Общение"
            5 -> "Новости"
            6 -> "Карты"
            7 -> "Работа"
            else -> if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) "Системные" else "Другое"
        }
    }

    /** Суперэллипс — форма значка как в iOS. */
    fun squirclePath(size: Float): Path {
        val path = Path()
        val r = size / 2
        for (i in 0..120) {
            val a = Math.PI * 2 * i / 120
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val x = r + r * sign(c) * abs(c).pow(0.4f)
            val y = r + r * sign(s) * abs(s).pow(0.4f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun squircle(drawable: Drawable, size: Int, kind: IconArt.Kind?, glass: Boolean): Bitmap {
        val square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        if (kind != null) {
            IconArt.draw(canvas, kind, size.toFloat())
        } else if (Build.VERSION.SDK_INT >= 26 && drawable is AdaptiveIconDrawable) {
            // у адаптивной иконки слои в 1,5 раза больше видимой области
            val extra = size / 4
            for (layer in listOfNotNull(drawable.background, drawable.foreground)) {
                layer.setBounds(-extra, -extra, size + extra, size + extra)
                layer.draw(canvas)
            }
        } else {
            canvas.drawColor(Color.WHITE)
            val pad = size / 9
            drawable.setBounds(pad, pad, size - pad, size - pad)
            drawable.draw(canvas)
        }
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val out = Canvas(result)
        val shape = squirclePath(size.toFloat())
        // сочнее: поднимаем насыщенность и у чужих значков
        if (glass) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.25f) })
        out.drawPath(shape, paint)
        if (glass) IconArt.gloss(out, shape, size.toFloat())
        square.recycle()
        return result
    }
}
