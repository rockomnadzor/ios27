package com.rockomnadzor.ioslauncher

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private val font by lazy { prefs.font() }
    private var scroll: ScrollView? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        build()
    }

    private fun build() {
        val y = scroll?.scrollY ?: 0
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        root.addView(label("Настройки", 34f, -16777216))

        root.section("Главный экран",
            action("Сделать главным экраном") { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) },
        )
        val names = listOf("Системные обои") + Prefs.WALLPAPERS.map { it.name }
        root.section("Обои", *names.mapIndexed { i, name ->
            action(if (prefs.wallpaper == i) "✓  $name" else "     $name") { prefs.wallpaper = i; build() }
        }.toTypedArray())
        root.section("Значки и виджеты",
            toggle("Эффект «жидкое стекло»", prefs.glass) { prefs.glass = it },
            toggle("Свои значки стандартных приложений", prefs.ownIcons) { prefs.ownIcons = it },
            toggle("5 значков в ряд", prefs.columns == 5) { prefs.columns = if (it) 5 else 4 },
            toggle("Названия под значками", prefs.labels) { prefs.labels = it },
            toggle("Виджеты часов и заряда", prefs.widgets) { prefs.widgets = it },
            toggle("Тёмные виджеты", prefs.darkWidgets) { prefs.darkWidgets = it },
        )
        root.section("Расположение",
            action("Сбросить расположение значков") { prefs.layout = ""; finishAffinity() },
        )
        root.addView(label(
            "Долгое нажатие на значок — перемещение и меню. Перетащи один значок на другой, чтобы создать папку. " +
                "Свайп вниз — поиск. Последняя страница — библиотека приложений.", 13f, 0xFF8E8E93.toInt(),
        ).apply { setPadding(dp(16), dp(16), dp(16), 0) })

        val view = ScrollView(this).apply { addView(root) }
        scroll = view
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFFF2F2F7.toInt())
            fitsSystemWindows = true
            addView(view)
        })
        view.post { view.scrollTo(0, y) }
        // фон светлый, поэтому значки в системных панелях делаем тёмными
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        }
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        typeface = font
        setTextColor(color)
    }

    private fun LinearLayout.section(title: String, vararg rows: View) {
        addView(label(title.uppercase(), 13f, 0xFF8E8E93.toInt()).apply { setPadding(dp(16), dp(20), 0, dp(8)) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(-1); cornerRadius = dp(14).toFloat() }
            rows.forEachIndexed { i, row ->
                if (i > 0) addView(View(context).apply { setBackgroundColor(0x338E8E93) },
                    LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(16) })
                addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        })
    }

    private fun action(title: String, run: () -> Unit) = label(title, 17f, 0xFF007AFF.toInt()).apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { run() }
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun toggle(title: String, value: Boolean, set: (Boolean) -> Unit) = Switch(this).apply {
        text = title
        typeface = font
        textSize = 17f
        setTextColor(-16777216)
        isChecked = value
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        trackTintList = ColorStateList(states, intArrayOf(0xFF34C759.toInt(), 0xFF8E8E93.toInt()))
        thumbTintList = ColorStateList.valueOf(-1)
        setPadding(dp(16), dp(12), dp(12), dp(12))
        setOnCheckedChangeListener { _, on -> set(on) }
    }
}
