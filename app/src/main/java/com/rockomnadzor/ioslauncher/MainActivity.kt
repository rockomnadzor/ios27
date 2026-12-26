package com.rockomnadzor.ioslauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity(), HomeView.Host {
    private lateinit var prefs: Prefs
    private lateinit var home: HomeView
    private lateinit var root: FrameLayout
    private var search: View? = null
    private var installed = emptyList<AppInfo>()
    private var loaded = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                home.battery = level * 100 / maxOf(1, scale)
                home.charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
            network()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindowsCompat()
        prefs = Prefs(this)
        home = HomeView(this, prefs, this)
        home.layout = Layout.parse(prefs.layout)
        root = FrameLayout(this).apply { addView(home) }
        setContentView(root)
        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
    }

    @Suppress("DEPRECATION")
    private fun android.view.Window.setDecorFitsSystemWindowsCompat() {
        if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
        else decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onResume() {
        super.onResume()
        reload()
        statusBar()
        network()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) statusBar()
    }

    /** Прячем строку Android и рисуем свою; системная выезжает свайпом сверху. */
    private fun statusBar() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val controller = window.insetsController ?: return
        if (prefs.iosStatus) {
            controller.systemBarsBehavior =
                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.statusBars())
        } else {
            controller.show(WindowInsets.Type.statusBars())
        }
        home.invalidate()
    }

    private fun network() {
        runCatching {
            val net = getSystemService(ConnectivityManager::class.java)
            val caps = net.getNetworkCapabilities(net.activeNetwork)
            home.wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) runCatching {
            getSystemService(TelephonyManager::class.java).signalStrength?.let { home.signal = it.level.coerceIn(1, 4) }
        }
        home.invalidate()
    }

    /** Список приложений мог измениться, пока нас не было на экране. */
    private fun reload() {
        val size = dp(64)
        thread {
            val list = Apps.load(this, size, prefs.ownIcons, prefs.glass)
            runOnUiThread {
                installed = list
                loaded = true
                home.apps = list.associateBy { it.id }
                home.post { sync() }
            }
        }
    }

    private fun sync() {
        if (!loaded || home.height == 0) return
        if (prefs.layout.isEmpty()) firstLayout()
        home.layout.sync(installed.map { it.id }, home::capacity)
        prefs.layout = home.layout.serialize()
        home.refresh()
    }

    /** Первый запуск: в док кладём телефон, сообщения, браузер и камеру. */
    private fun firstLayout() {
        val wanted = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent("android.media.action.STILL_IMAGE_CAMERA"),
        )
        val dock = wanted.mapNotNull { intent ->
            val pkg = packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
            installed.firstOrNull { it.packageName == pkg }?.id
        }.distinct()
        home.layout = Layout(dock = dock.map { Item.App(it) as Item }.toMutableList())
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        closeSearch()
        home.goHome()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (search != null) closeSearch() else home.back()
    }

    // ---------- действия с главного экрана ----------

    private fun open(intent: Intent) {
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun launch(app: AppInfo) {
        closeSearch()
        open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    }

    override fun appMenu(app: AppInfo, folder: Item.Folder?) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        actions.add("О приложении" to {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
        })
        if (folder != null) actions.add("Убрать из папки" to {
            home.layout.takeOut(folder, app.id, home::capacity)
            save()
            home.refresh()
        })
        actions.add("Удалить приложение" to { uninstall(app) })
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(app.label)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    override fun uninstall(app: AppInfo) =
        open(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))

    override fun rename(folder: Item.Folder) {
        val input = EditText(this).apply {
            setText(folder.name)
            setSingleLine()
            selectAll()
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Название папки")
            .setView(input)
            .setPositiveButton("Готово") { _, _ ->
                folder.name = input.text.toString().trim().ifEmpty { "Папка" }
                save()
                home.invalidate()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun settings() = open(Intent(this, SettingsActivity::class.java))

    override fun openClock() = open(Intent(AlarmClock.ACTION_SHOW_ALARMS))

    override fun openBattery() = open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))

    override fun save() {
        if (!loaded) return
        if (prefs.layout.isEmpty()) return
        prefs.layout = home.layout.serialize()
    }

    // ---------- поиск ----------

    override fun search() {
        if (search != null) return
        val font = prefs.font()
        var shown = installed
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    addView(ImageView(context), LinearLayout.LayoutParams(dp(44), dp(44)))
                    addView(TextView(context).apply {
                        textSize = 17f
                        typeface = font
                        setTextColor(-1)
                        setPadding(dp(14), 0, 0, 0)
                    })
                }
                (row.getChildAt(0) as ImageView).setImageBitmap(shown[position].icon)
                (row.getChildAt(1) as TextView).text = shown[position].label
                return row
            }
        }
        val input = EditText(this).apply {
            hint = "Поиск"
            typeface = font
            textSize = 17f
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextColor(-1)
            setHintTextColor(0x99FFFFFF.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(0x33FFFFFF)
                cornerRadius = dp(14).toFloat()
            }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                val q = s.toString().trim()
                shown = installed.filter { it.label.contains(q, ignoreCase = true) }
                    .sortedByDescending { it.label.startsWith(q, ignoreCase = true) }
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        input.setOnEditorActionListener { _, _, _ ->
            shown.firstOrNull()?.let { launch(it) }
            true
        }
        val list = ListView(this).apply {
            this.adapter = adapter
            divider = null
            setOnItemClickListener { _, _, position, _ -> launch(shown[position]) }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF2101014.toInt())
            setPadding(dp(16), dp(12), dp(16), 0)
            isClickable = true
            val bar = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply {
                    text = "Отмена"
                    typeface = font
                    textSize = 16f
                    setTextColor(0xFF64B5FF.toInt())
                    setPadding(dp(12), dp(12), 0, dp(12))
                    setOnClickListener { closeSearch() }
                })
            }
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                var top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                var bottom = insets.systemWindowInsetBottom
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    top = i.top
                    bottom = i.bottom
                }
                v.setPadding(dp(16), top + dp(12), dp(16), bottom)
                insets
            }
        }
        search = panel
        root.addView(panel)
        panel.requestApplyInsets()
        panel.alpha = 0f
        panel.translationY = -dp(40).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(220).start()
        input.requestFocus()
        input.postDelayed({ getSystemService(InputMethodManager::class.java).showSoftInput(input, 0) }, 100)
    }

    private fun closeSearch() {
        val panel = search ?: return
        search = null
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(panel.windowToken, 0)
        panel.animate().alpha(0f).setDuration(150).withEndAction { root.removeView(panel) }.start()
    }
}
