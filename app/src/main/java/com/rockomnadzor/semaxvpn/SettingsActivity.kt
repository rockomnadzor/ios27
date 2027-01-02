package com.rockomnadzor.semaxvpn

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private val store by lazy { Store(this) }
    private lateinit var page: LinearLayout

    private fun dp(v: Int) = (v * d).toInt()

    private val agents = linkedMapOf("own" to "Semax VPN", Agent.HAPP to "Happ", Agent.INCY to "Incy",
        Agent.CUSTOM to "Свой")
    private val resolvers = linkedMapOf("auto" to "Авто", "cloudflare" to "Cloudflare", "google" to "Google",
        "adguard" to "AdGuard (без рекламы)", "quad9" to "Quad9")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0
        window.navigationBarColor = 0
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }
        val scroll = ScrollView(this).apply {
            addView(page)
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        }
        setContentView(FrameLayout(this).apply {
            addView(Aurora(this@SettingsActivity))
            addView(scroll, FrameLayout.LayoutParams(
                minOf(resources.displayMetrics.widthPixels, dp(520)), -1, Gravity.CENTER_HORIZONTAL))
        })
        render()
    }

    private fun text(value: String, size: Float, color: Int = -1, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun section(title: String) = page.addView(text(title, 13f, 0x90FFFFFF.toInt()).apply {
        setPadding(dp(8), dp(20), 0, dp(2))
    })

    private fun add(view: View) =
        page.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

    private fun row(title: String, value: String, click: () -> Unit) = add(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Glass(22 * d, 1.2f * d)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(text(title, 15f))
        if (value.isNotEmpty()) addView(text(value, 12f, 0x90FFFFFF.toInt()))
        setOnClickListener { click() }
    })

    private fun toggle(title: String, value: Boolean, change: (Boolean) -> Unit) = add(Switch(this).apply {
        text = title
        textSize = 15f
        setTextColor(-1)
        background = Glass(22 * d, 1.2f * d)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        isChecked = value
        setOnCheckedChangeListener { _, checked -> change(checked) }
    })

    private fun choose(title: String, options: Map<String, String>, current: String, done: (String) -> Unit) {
        val keys = options.keys.toList()
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(options.values.toTypedArray(), keys.indexOf(current)) { dialog, which ->
                dialog.dismiss()
                done(keys[which])
            }.show()
    }

    private fun render() {
        page.removeAllViews()
        page.addView(text("‹  Настройки", 26f, bold = true).apply { setOnClickListener { finish() } })

        section("ПОДПИСКИ")
        row("User-Agent: ${agents[store.agent]}", Agent.userAgent(store.agent, store.customAgent, store.seed)) {
            choose("Представляться как", agents, store.agent) {
                store.agent = it
                if (it == Agent.CUSTOM) customAgent() else render()
            }
        }
        if (store.agent == Agent.HAPP || store.agent == Agent.INCY) {
            toggle("Отправлять ID устройства (HWID)", store.sendHwid) { store.sendHwid = it }
        }
        toggle("Обновлять при запуске", store.autoUpdate) { store.autoUpdate = it }
        row("Мои подписки", "Всего: ${store.subscriptions.size}") { subscriptions() }

        section("СОЕДИНЕНИЕ")
        toggle("Подключаться при запуске", store.autoConnect) { store.autoConnect = it }
        toggle("Российские сайты напрямую", store.directRu) { store.directRu = it }
        row("DNS", resolvers[store.dns] ?: "") {
            choose("DNS", resolvers, store.dns) { store.dns = it; render() }
        }
        row("Приложения мимо VPN", "Выбрано: ${store.bypass.size}") { apps() }
        row("Постоянный VPN", "Системная настройка: всегда включён и блокировка без VPN") {
            runCatching { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
        }
    }

    private fun customAgent() {
        val field = EditText(this).apply { setText(store.customAgent); hint = "Например, v2rayTun/5.0" }
        AlertDialog.Builder(this).setTitle("Свой User-Agent").setView(field)
            .setPositiveButton("Сохранить") { _, _ -> store.customAgent = field.text.toString(); render() }
            .setOnCancelListener { render() }.show()
    }

    private fun subscriptions() {
        val all = store.subscriptions.sorted()
        if (all.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Нажми, чтобы удалить")
            .setItems(all.toTypedArray()) { _, which ->
                val address = all[which]
                AlertDialog.Builder(this).setTitle("Удалить подписку и её серверы?").setMessage(address)
                    .setPositiveButton("Удалить") { _, _ ->
                        store.subscriptions = store.subscriptions - address
                        val servers = store.servers()
                        if (servers.any { it.source == address && it.id == store.selected }) Tunnel.stop(this)
                        servers.removeAll { it.source == address }
                        store.save(servers)
                        if (servers.none { it.id == store.selected }) store.selected = servers.firstOrNull()?.id ?: ""
                        render()
                    }
                    .setNegativeButton("Отмена", null).show()
            }.show()
    }

    private fun apps() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val chosen = store.bypass.toMutableSet()
        AlertDialog.Builder(this).setTitle("Мимо VPN")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(),
                BooleanArray(apps.size) { apps[it].first in chosen }) { _, which, checked ->
                if (checked) chosen.add(apps[which].first) else chosen.remove(apps[which].first)
            }
            .setPositiveButton("Готово") { _, _ -> store.bypass = chosen; render() }
            .setNegativeButton("Отмена", null).show()
    }
}
