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
    var iosStatus: Boolean
        get() = p.getBoolean("iosstatus", true)
        set(v) = p.edit().putBoolean("iosstatus", v).apply()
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
            // фон сверху, фон снизу, светлый и яркий цвета волн
            w("Волны", 0xFF04102E, 0xFF0B2E7A, 0xFF5CC8FF, 0xFF2557E6),
            w("Лагуна", 0xFF032A30, 0xFF06606B, 0xFF7BF0D6, 0xFF1192B8),
            w("Закат", 0xFF2A0B3F, 0xFF8A2457, 0xFFFFB27A, 0xFFE2466B),
            w("Ночь", 0xFF020205, 0xFF10122B, 0xFF6F6BD8, 0xFF24215C),
            w("Жемчуг", 0xFF9DB4D6, 0xFF6F8CB8, 0xFFF4F8FF, 0xFFB7C9EA),
        )
    }
}
