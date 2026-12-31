package com.rockomnadzor.semax

import android.content.Context
import android.content.SharedPreferences

/** Настройки лежат в самом MAX: модуль работает внутри его процесса. */
object Prefs {
    lateinit var store: SharedPreferences

    fun init(context: Context) {
        store = context.getSharedPreferences("semax", Context.MODE_PRIVATE)
    }

    class Option(val key: String, val title: String, val min: Int, val max: Int, val initial: Int, val unit: String)

    val BLUR = Option("blur", "Размытие", 0, 40, 14, " dp")
    val REFRACT = Option("refract", "Преломление", 0, 200, 100, "%")
    val TINT = Option("tint", "Плотность оттенка", 0, 100, 28, "%")
    val GLARE = Option("glare", "Блики по краю", 0, 100, 60, "%")
    val CORNER = Option("corner", "Округлость", 0, 40, 32, " dp")
    val SIDE = Option("side", "Отступ по бокам", 0, 60, 14, " dp")
    val LIFT = Option("lift", "Отступ снизу", 0, 40, 8, " dp")
    val options = listOf(BLUR, REFRACT, TINT, GLARE, CORNER, SIDE, LIFT)

    /** Оттенок стекла; 0 — под тему: белый в светлой, тёмный в тёмной. */
    val tints = listOf(
        "Под тему" to 0, "Белый" to 0xFFFFFF, "Чёрный" to 0x000000,
        "Синий" to 0x2F6BFF, "Фиолетовый" to 0x8A5CF6, "Розовый" to 0xFF4F8B,
    )

    fun number(option: Option) = store.getInt(option.key, option.initial).coerceIn(option.min, option.max)
    var ghost: Boolean
        get() = store.getBoolean("ghost", true)
        set(value) = store.edit().putBoolean("ghost", value).apply()
    var glass: Boolean
        get() = store.getBoolean("glass", true)
        set(value) = store.edit().putBoolean("glass", value).apply()
    var tint: Int
        get() = store.getInt("color", 0).coerceIn(0, tints.lastIndex)
        set(value) = store.edit().putInt("color", value).apply()
    var blocked: Int
        get() = store.getInt("blocked", 0)
        set(value) = store.edit().putInt("blocked", value).apply()
}
