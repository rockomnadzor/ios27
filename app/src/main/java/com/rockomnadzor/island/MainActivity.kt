package com.rockomnadzor.island

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val font by lazy { Typeface.createFromAsset(assets, "fonts/inter.ttf") }
    private lateinit var root: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        build()
    }

    private fun granted(setting: String, service: Class<*>): Boolean {
        val list = Settings.Secure.getString(contentResolver, setting).orEmpty()
        return list.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(this, service) }
    }

    private fun build() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        root.addView(text("Динамический остров", 30f, -1, 700).apply { setPadding(dp(4), dp(8), 0, 0) })

        val access = granted(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, IslandService::class.java)
        val notify = granted("enabled_notification_listeners", Listener::class.java)
        section("Разрешения")
        card(
            row("Показ поверх строки состояния", if (access) "Включено" else "Нажми и включи «Динамический остров»", access) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            row("Музыка и уведомления", if (notify) "Включено" else "Нажми и разреши доступ", notify) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
        )
        if (!access || !notify) {
            card(row("Пишет «Настройка ограничена»?",
                "Открой сведения о приложении, меню ⋮ → «Разрешить ограниченные настройки»", null) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }

        section("Что показывать")
        card(
            toggle("music", "Музыка"),
            toggle("notes", "Уведомления"),
            toggle("live", "Таймер и звонок"),
            toggle("charge", "Зарядка"),
            toggle("ringer", "Беззвучный режим"),
            toggle("torch", "Фонарик"),
            toggle("idle", "Остров, когда ничего не происходит"),
            toggle("private", "Скрывать текст на экране блокировки"),
        )

        section("Подгонка под камеру")
        card(
            slider("y", "Выше — ниже", -20, 40, 0),
            slider("x", "Левее — правее", -160, 160, 0),
            slider("width", "Ширина", 60, 220, 112),
            slider("height", "Высота", 22, 48, 33),
        )

        section("Проверка")
        card(
            row("Показать уведомление", "Нужны оба разрешения", null) {
                Hub.alert?.invoke(Hub.Alert(Hub.Kind.NOTE, "Проверка", "Подержи палец, чтобы развернуть остров"))
            },
            row("Показать зарядку", "Анимация подключения", null) {
                Hub.alert?.invoke(Hub.Alert(Hub.Kind.CHARGE, "Зарядка", value = 72))
            },
        )
        section("Сброс")
        card(row("Вернуть настройки по умолчанию", "Что показывать, положение и размер острова", null) { askReset() })
        root.addView(text("Нажатие открывает приложение, долгое нажатие разворачивает, смахивание вбок убирает. " +
            "В горизонтальном режиме остров прячется.", 13f, GRAY, 500).apply { setPadding(dp(16), dp(16), dp(16), 0) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            fitsSystemWindows = true
            addView(root)
        })
    }

    private fun askReset() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Сбросить настройки?")
            .setMessage("Все переключатели и ползунки вернутся к значениям по умолчанию. Разрешения останутся.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сбросить") { _, _ ->
                prefs.reset()
                build()
            }
            .show()
    }

    private fun text(s: String, size: Float, color: Int, weight: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = font
        fontVariationSettings = "'wght' $weight"
    }

    private fun section(title: String) {
        root.addView(text(title.uppercase(), 13f, GRAY, 500).apply { setPadding(dp(16), dp(20), 0, dp(8)) })
    }

    private fun card(vararg rows: View) {
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1C1C1E.toInt()); cornerRadius = dp(18).toFloat() }
            rows.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun row(title: String, detail: String, done: Boolean?, click: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(text(title, 17f, -1, 500))
        val color = when (done) { true -> 0xFF30D158.toInt(); false -> 0xFF0A84FF.toInt(); null -> GRAY }
        addView(text(detail, 13f, color, 500))
        setOnClickListener { click() }
    }

    private fun toggle(key: String, title: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(2), 0, dp(2))
        addView(text(title, 17f, -1, 500), LinearLayout.LayoutParams(0, -2, 1f))
        addView(GlassSwitch(context, prefs.flag(key), true) { prefs.set(key, it) })
    }

    private fun slider(key: String, title: String, from: Int, to: Int, fallback: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
        addView(text(title, 15f, -1, 500))
        addView(SeekBar(context).apply {
            max = to - from
            progress = prefs.number(key, fallback) - from
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    if (user) prefs.set(key, value + from)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private companion object {
        const val GRAY = 0xFF8E8E93.toInt()
    }
}
