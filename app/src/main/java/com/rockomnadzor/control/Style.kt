package com.rockomnadzor.control

import android.content.Context

/** Всё, что в панели и полоске можно настроить. */
class Style(context: Context) {
    private val prefs = PanelService.prefs(context)

    fun number(option: Option) = prefs.getInt(option.key, option.initial).coerceIn(option.min, option.max)
    fun flag(option: Flag) = prefs.getBoolean(option.key, option.initial)

    val handleColor get() = handles.getOrElse(prefs.getInt("hcolor", 0)) { handles[0] }.second

    /** Значение в долях: 100 → 1.0. */
    fun part(option: Option) = number(option) / 100f

    class Option(val key: String, val title: String, val min: Int, val max: Int, val initial: Int, val unit: String = "%")
    class Flag(val key: String, val title: String, val initial: Boolean)

    companion object {
        val BLUR = Option("blur", "Размытие фона", 0, 100, 100)
        val DIM = Option("dim", "Затемнение фона", 0, 100, 50)
        val FROST = Option("frost", "Матовость стекла", 0, 100, 60)
        val SHADE = Option("shade", "Темнота стекла", 0, 70, 34)
        val LIFT = Option("lift", "Белизна стекла", 0, 50, 17)
        val REFRACT = Option("refract", "Преломление", 0, 250, 100)
        val GLARE = Option("glare", "Блики", 0, 250, 100)
        val CORNER = Option("corner", "Округлость плиток", 20, 100, 100)
        val ICON = Option("icon", "Размер значков", 60, 130, 100)
        val SIZE = Option("size", "Размер панели", 75, 100, 100)
        val SPEED = Option("speed", "Скорость анимаций", 40, 250, 100)
        val BOUNCE = Option("bounce", "Упругость", 0, 100, 35)
        val LENGTH = Option("hlen", "Длина полоски", 40, 600, 104, " dp")
        val THICK = Option("hthick", "Толщина полоски", 3, 18, 6, " dp")
        val ALPHA = Option("halpha", "Видимость полоски", 0, 100, 85)

        val REFRACTION = Flag("refraction", "Преломление стекла", true)
        val LABELS = Flag("labels", "Подписи под кнопками", false)
        val STATUS = Flag("status", "Строка состояния", true)
        val BUTTONS = Flag("buttons", "Кнопки «+» и выключения", true)
        val HAPTIC = Flag("haptic", "Вибрация при нажатии", true)

        /** Цвет включённых кнопок; 0 — как в iOS, у каждой свой. */
        val accents = listOf(
            "Как в iOS" to 0, "Синий" to 0xFF0A84FF.toInt(), "Зелёный" to 0xFF34C759.toInt(),
            "Оранжевый" to 0xFFFF9F0A.toInt(), "Розовый" to 0xFFFF375F.toInt(), "Фиолетовый" to 0xFFBF5AF2.toInt(),
        )
        /** Оттенок затемнения фона. */
        val backgrounds = listOf(
            "Графит" to 0x2A2624, "Чёрный" to 0x000000, "Синий" to 0x0B1A33,
            "Фиолетовый" to 0x221033, "Зелёный" to 0x0C2418, "Бордовый" to 0x2E0C12,
        )
        val handles = listOf(
            "Белая" to 0xFFFFFF, "Чёрная" to 0x000000, "Синяя" to 0x0A84FF,
            "Зелёная" to 0x34C759, "Розовая" to 0xFF375F, "Фиолетовая" to 0xBF5AF2,
        )
        const val LIQUID = 0
        const val GREY = 1
        const val DARK = 2
        val themes = listOf("Жидкое стекло", "Серая матовая", "Тёмная")
        val entrances = listOf("Сверху", "Снизу", "Из центра")

        /** Готовые наборы вида стекла и фона. */
        val presets = listOf(
            "Как в iOS" to mapOf<Option, Int>(),
            "Прозрачное" to mapOf(BLUR to 35, DIM to 20, FROST to 10, SHADE to 14, LIFT to 8, REFRACT to 160, GLARE to 130),
            "Матовое" to mapOf(FROST to 100, SHADE to 24, LIFT to 26, REFRACT to 50, GLARE to 60),
            "Тёмное" to mapOf(DIM to 85, SHADE to 60, LIFT to 8, GLARE to 70),
        )
        val glass = listOf(BLUR, DIM, FROST, SHADE, LIFT, REFRACT, GLARE)
        val shape = listOf(SIZE, CORNER, ICON)
        val motion = listOf(SPEED, BOUNCE)
        val flags = listOf(LABELS, STATUS, BUTTONS, HAPTIC)
    }
}
