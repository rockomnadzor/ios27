package com.rockomnadzor.ioslauncher

import android.content.Context
import android.graphics.Typeface

class Wallpaper(val name: String, val colors: IntArray)

class Prefs(private val context: Context) {
    private val p = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** 0 — системные обои, дальше номер в WALLPAPERS + 1 */
    var wallpaper: Int
        get() = p.getInt("wallpaper", 1)
        set(v) = p.edit().putInt("wallpaper", v).apply()
    var columns: Int
        get() = p.getInt("columns", 4)
        set(v) = p.edit().putInt("columns", v).apply()
    var labels: Boolean
        get() = p.getBoolean("labels", true)
        set(v) = p.edit().putBoolean("labels", v).apply()
    var widgets: Boolean
        get() = p.getBoolean("widgets", true)
        set(v) = p.edit().putBoolean("widgets", v).apply()
    var darkWidgets: Boolean
        get() = p.getBoolean("darkwidgets", false)
        set(v) = p.edit().putBoolean("darkwidgets", v).apply()
    var glass: Boolean
        get() = p.getBoolean("glass", true)
        set(v) = p.edit().putBoolean("glass", v).apply()
    var ownIcons: Boolean
        get() = p.getBoolean("ownicons", true)
        set(v) = p.edit().putBoolean("ownicons", v).apply()
    var layout: String
        get() = p.getString("layout", "").orEmpty()
        set(v) = p.edit().putString("layout", v).apply()

    fun font(): Typeface = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")

    companion object {
        private fun w(name: String, vararg c: Long) = Wallpaper(name, IntArray(c.size) { c[it].toInt() })
        val WALLPAPERS = listOf(
            w("Аврора", 0xFF0A1AFF, 0xFFB01CFF, 0xFFFF4D6D),
            w("Океан", 0xFF0022CC, 0xFF0095FF, 0xFF00F5C8),
            w("Закат", 0xFF5B00E0, 0xFFFF1F71, 0xFFFFB000),
            w("Ночь", 0xFF02030F, 0xFF14207A, 0xFF7A2BFF),
            w("Сакура", 0xFFFF9AD5, 0xFFFF3D9A, 0xFF8A4DFF),
        )
    }
}
