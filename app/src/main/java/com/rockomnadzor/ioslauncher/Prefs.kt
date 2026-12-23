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
    var layout: String
        get() = p.getString("layout", "").orEmpty()
        set(v) = p.edit().putString("layout", v).apply()

    fun font(): Typeface = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")

    companion object {
        private fun w(name: String, vararg c: Long) = Wallpaper(name, IntArray(c.size) { c[it].toInt() })
        val WALLPAPERS = listOf(
            w("Аврора", 0xFF1B2A6B, 0xFF7B3FA0, 0xFFF08A7D),
            w("Океан", 0xFF03254E, 0xFF1167A8, 0xFF67D5D0),
            w("Закат", 0xFF33185C, 0xFFC0456B, 0xFFFFB45C),
            w("Ночь", 0xFF000000, 0xFF10152B, 0xFF27325C),
            w("Сакура", 0xFFF7B7D0, 0xFFE58BB4, 0xFF9A7BD1),
        )
    }
}
