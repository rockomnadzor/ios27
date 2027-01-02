package com.rockomnadzor.semaxvpn

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import core.Core
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newFixedThreadPool(6)
    private val store by lazy { Store(this) }
    private val pings = HashMap<String, String>()

    private lateinit var aurora: Aurora
    private lateinit var power: PowerButton
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var down: TextView
    private lateinit var up: TextView
    private lateinit var list: LinearLayout
    private var check = ""
    private var applied = ""
    private var last = Tunnel.State.OFF

    private fun dp(v: Int) = (v * d).toInt()

    private fun text(value: String, size: Float, color: Int = -1, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun card(glow: Int = 0) = Glass(22 * d, 1.2f * d, glow)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0
        window.navigationBarColor = 0
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("Semax VPN", 28f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("⚙", 22f).apply {
            gravity = Gravity.CENTER
            background = card()
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(10) })
        header.addView(text("+", 28f).apply {
            gravity = Gravity.CENTER
            background = card()
            setOnClickListener { addDialog() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        page.addView(header)

        power = PowerButton(this).apply { setOnClickListener { toggle() } }
        page.addView(power, LinearLayout.LayoutParams(-1, dp(240)))
        status = text("", 22f, bold = true).apply { gravity = Gravity.CENTER }
        page.addView(status)
        detail = text("", 14f, 0xB0FFFFFF.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(16)) }
        page.addView(detail)

        val speeds = LinearLayout(this)
        fun speed(title: String): TextView {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = card()
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            box.addView(text(title, 13f, 0x90FFFFFF.toInt()))
            val value = text("—", 18f, bold = true)
            box.addView(value)
            speeds.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            return value
        }
        down = speed("↓ Загрузка")
        up = speed("↑ Отдача")
        page.addView(speeds)

        val actions = LinearLayout(this).apply { setPadding(0, dp(20), 0, dp(4)); gravity = Gravity.CENTER_VERTICAL }
        actions.addView(text("Серверы", 19f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        fun chip(title: String, run: () -> Unit) = actions.addView(text(title, 13f).apply {
            background = card()
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { run() }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        chip("Проверить") { pingAll() }
        chip("Обновить") { refresh() }
        page.addView(actions)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(list)

        aurora = Aurora(this)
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
            addView(aurora)
            // на планшете и в альбомной ориентации колонка не растягивается
            addView(scroll, FrameLayout.LayoutParams(
                minOf(resources.displayMetrics.widthPixels, dp(520)), -1, Gravity.CENTER_HORIZONTAL))
        })

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        incoming(intent)
        applied = store.tunnelSettings
        if (savedInstanceState == null) {
            if (store.autoUpdate) store.subscriptions.forEach { subscribe(it) }
            if (store.autoConnect && Tunnel.state == Tunnel.State.OFF &&
                store.servers().any { it.id == store.selected } && VpnService.prepare(this) == null
            ) Tunnel.start(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming(intent)
    }

    private fun incoming(intent: Intent) {
        val link = intent.data?.toString() ?: return
        intent.data = null
        // ссылка пришла из другого приложения — добавляем только с согласия
        AlertDialog.Builder(this).setTitle("Добавить сервер?").setMessage(link.take(160))
            .setPositiveButton("Добавить") { _, _ -> import(link) }
            .setNegativeButton("Отмена", null).show()
    }

    override fun onResume() {
        super.onResume()
        Tunnel.changed = { render() }
        if (applied != store.tunnelSettings) {
            applied = store.tunnelSettings
            reconnect()
        }
        render()
        main.post(tick)
    }

    override fun onPause() {
        Tunnel.changed = null
        main.removeCallbacks(tick)
        super.onPause()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (Tunnel.state == Tunnel.State.ON) {
                val seconds = (SystemClock.elapsedRealtime() - Tunnel.since) / 1000
                status.text = "Подключено · %02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
                down.text = rate(Core.down())
                up.text = rate(Core.up())
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun rate(bytes: Long) = when {
        bytes >= 1_048_576 -> "%.1f МБ/с".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "${bytes / 1024} КБ/с"
        else -> "$bytes Б/с"
    }

    private fun render() {
        val state = Tunnel.state
        power.state = state
        aurora.connected = state == Tunnel.State.ON
        val servers = store.servers()
        val current = servers.firstOrNull { it.id == store.selected }
        status.text = when (state) {
            Tunnel.State.OFF -> "Отключено"
            Tunnel.State.STARTING -> "Подключаюсь…"
            Tunnel.State.ON -> "Подключено"
        }
        if (state != Tunnel.State.ON) {
            down.text = "—"
            up.text = "—"
            check = ""
        } else if (last != Tunnel.State.ON && current != null) {
            verify(current)
        }
        last = state
        detail.text = when {
            state == Tunnel.State.OFF && Tunnel.error.isNotEmpty() -> Tunnel.error
            current == null -> "Добавь сервер кнопкой +"
            check.isNotEmpty() -> "${current.name} · $check"
            else -> current.name
        }

        list.removeAllViews()
        if (servers.isEmpty()) {
            list.addView(text("Пока пусто. Вставь ссылку vless://, hy2://, trojan://, ключ vpn://, подписку " +
                "или файл AmneziaWG.", 14f, 0x90FFFFFF.toInt()).apply {
                background = card()
                setPadding(dp(16), dp(18), dp(16), dp(18))
            })
        }
        for (server in servers) list.addView(row(server), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun row(server: Server) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = card(if (server.id == store.selected) 0xFF8B7BFF.toInt() else 0)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        val names = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        names.addView(text(server.name, 16f, bold = true).apply { maxLines = 1 })
        names.addView(text("${server.kind} · ${server.address}", 12f, 0x90FFFFFF.toInt()).apply { maxLines = 1 })
        addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(pings[server.id] ?: "", 13f, 0xFF34E0A1.toInt()))
        setOnClickListener {
            if (store.selected != server.id) {
                store.selected = server.id
                render()
                reconnect()
            }
        }
        setOnLongClickListener { edit(server); true }
    }

    private fun toggle() {
        if (Tunnel.state != Tunnel.State.OFF) return Tunnel.stop(this)
        if (store.servers().none { it.id == store.selected }) return addDialog()
        val ask = VpnService.prepare(this)
        if (ask != null) startActivityForResult(ask, VPN) else Tunnel.start(this)
    }

    private fun reconnect() {
        if (Tunnel.state == Tunnel.State.ON) {
            last = Tunnel.State.STARTING
            Tunnel.start(this)
        }
    }

    /** Туннель поднят — ещё не значит, что сервер отвечает. Проверяем. */
    private fun verify(server: Server) {
        check = "проверяю сервер…"
        work.execute {
            val result = runCatching { Core.ping(server.proxy.toString().withName()) }
            main.post {
                check = result.fold({ "отвечает, $it мс" }, { "сервер не отвечает" })
                if (Tunnel.state == Tunnel.State.ON) detail.text = "${server.name} · $check"
            }
        }
    }

    private fun String.withName() = org.json.JSONObject(this).put("name", "ping").toString()

    private fun pingAll() {
        for (server in store.servers()) {
            pings[server.id] = "…"
            work.execute {
                val result = runCatching { Core.ping(server.proxy.toString().withName()) }
                main.post {
                    pings[server.id] = result.fold({ "$it мс" }, { "нет ответа" })
                    render()
                }
            }
        }
        render()
    }

    private fun edit(server: Server) {
        val field = EditText(this).apply { setText(server.name) }
        AlertDialog.Builder(this).setTitle(server.kind).setView(field)
            .setPositiveButton("Сохранить") { _, _ ->
                val all = store.servers()
                all.firstOrNull { it.id == server.id }?.name = field.text.toString().ifBlank { server.name }
                store.save(all)
                render()
            }
            .setNeutralButton("Удалить") { _, _ ->
                if (store.selected == server.id && Tunnel.state != Tunnel.State.OFF) Tunnel.stop(this)
                val all = store.servers()
                all.removeAll { it.id == server.id }
                store.save(all)
                if (store.selected == server.id) store.selected = all.firstOrNull()?.id ?: ""
                render()
            }
            .setNegativeButton("Отмена", null).show()
    }

    private fun addDialog() {
        val options = arrayOf("Вставить из буфера", "Ввести ссылку или конфиг", "Открыть файл (.conf)", "Подписка по адресу")
        AlertDialog.Builder(this).setTitle("Добавить").setItems(options) { _, which ->
            when (which) {
                0 -> {
                    val clip = getSystemService(ClipboardManager::class.java).primaryClip
                    import(clip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty())
                }
                1 -> ask("Ссылка или конфиг", "vless://…") { import(it) }
                2 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), FILE)
                3 -> ask("Адрес подписки", "https://…") { subscribe(it.trim()) }
            }
        }.show()
    }

    private fun ask(title: String, hint: String, done: (String) -> Unit) {
        val field = EditText(this).apply { this.hint = hint; maxLines = 8 }
        AlertDialog.Builder(this).setTitle(title).setView(field)
            .setPositiveButton("Добавить") { _, _ -> done(field.text.toString()) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    private fun import(value: String) {
        val text = value.trim()
        if (text.startsWith("http://") || text.startsWith("https://")) return subscribe(text)
        val found = Links.parse(text)
        if (found.isEmpty()) return toast("Не нашёл здесь ни одного сервера")
        store.add(found)
        toast("Добавлено: ${found.size}")
        render()
    }

    private fun subscribe(address: String) {
        toast("Загружаю подписку…")
        work.execute {
            val result = runCatching {
                val connection = URL(address).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                val kind = store.agent
                connection.setRequestProperty("User-Agent", Agent.userAgent(kind, store.customAgent, store.seed))
                // панели с лимитом устройств без этих заголовков отдают пустую подписку
                if (store.sendHwid && (kind == Agent.HAPP || kind == Agent.INCY)) {
                    connection.setRequestProperty("x-hwid", Agent.hwid(kind, store.seed))
                    connection.setRequestProperty("x-device-os", "Android")
                    connection.setRequestProperty("x-ver-os", Build.VERSION.RELEASE)
                    connection.setRequestProperty("x-device-model", Build.MODEL.filter { it.code in 32..126 })
                }
                Links.parse(connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))
            }
            main.post {
                val found = result.getOrNull()
                if (found.isNullOrEmpty()) {
                    toast("Подписка не загрузилась или в ней нет подходящих серверов")
                } else {
                    store.add(found, address)
                    store.subscriptions = store.subscriptions + address
                    toast("Серверов в подписке: ${found.size}")
                    render()
                }
            }
        }
    }

    private fun refresh() {
        if (store.subscriptions.isEmpty()) return toast("Подписок пока нет")
        store.subscriptions.forEach { subscribe(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == VPN) Tunnel.start(this)
        if (requestCode == FILE) {
            val uri = data?.data ?: return
            val text = runCatching {
                contentResolver.openInputStream(uri)!!.use { it.readBytes() }.toString(Charsets.UTF_8)
            }.getOrNull() ?: return toast("Файл не читается")
            import(text)
        }
    }

    private companion object {
        const val VPN = 1
        const val FILE = 2
    }
}
