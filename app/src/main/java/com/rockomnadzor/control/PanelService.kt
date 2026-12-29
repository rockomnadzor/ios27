package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.io.File
import kotlin.concurrent.thread

/** Держит ручку у края экрана и показывает панель поверх приложений. */
class PanelService : Service() {
    private lateinit var windows: WindowManager
    private var panel: PanelView? = null
    private var handle: Handle? = null
    private var editor: View? = null
    private var outdated = false
    /** Насколько вытянута панель, пока палец ведёт её с полоски; null — палец отпущен. */
    private var pulled: Float? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        windows = getSystemService(WindowManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("panel", "Пункт управления", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, OpenActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "panel")
            .setSmallIcon(R.drawable.tile)
            .setContentTitle("Пункт управления")
            .setContentText("Нажми, чтобы открыть")
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, note)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        // во время жеста окно полоски не пересоздаём
        if (pulled == null) showHandle()
        // сервис Shizuku поднимаем заранее, чтобы первое открытие не ждало
        if (Shell.granted()) Shell.run(this, "true")
        if (intent?.action == OPEN) open()
        if (intent?.action == EDIT) editHandle()
        return START_STICKY
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** Окно полоски у своего края на сохранённом месте. */
    private fun handleParams(style: Style, side: Int): WindowManager.LayoutParams {
        val flat = side == TOP || side == BOTTOM
        val screen = if (flat) resources.displayMetrics.widthPixels else resources.displayMetrics.heightPixels
        val long = minOf(dp(style.number(Style.LENGTH) + 26), screen)
        val thin = dp(maxOf(30, style.number(Style.THICK) + 20))
        val params = WindowManager.LayoutParams(
            if (flat) long else thin, if (flat) thin else long, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = when (side) {
            LEFT -> Gravity.TOP or Gravity.LEFT
            RIGHT -> Gravity.TOP or Gravity.RIGHT
            TOP -> Gravity.TOP or Gravity.LEFT
            else -> Gravity.BOTTOM or Gravity.LEFT
        }
        // после поворота полоска не должна уехать за экран
        val offset = Geometry.offset(position(this, side), screen, long)
        if (flat) params.x = offset else params.y = offset
        return params
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBar(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun removeHandle() {
        handle?.let { windows.removeView(it) }
        handle = null
    }

    private fun showHandle() {
        // новое окно легло бы поверх панели и забирало бы её касания: пересоздадим после закрытия
        if (panel != null && handle != null) {
            outdated = true
            return
        }
        outdated = false
        removeHandle()
        // со старым окном пропадает и жест на нём: панель доезжает сама
        if (pulled != null) {
            pulled = null
            panel?.settle(true)
        }
        val prefs = prefs(this)
        if (!prefs.getBoolean("handle", true) || editor != null) return
        val style = Style(this)
        val side = side(this)
        val params = handleParams(style, side)
        var floating = false
        val view = Handle(this, side, style, object : Handle.Events {
            override fun tap() = open()
            override fun pullStart() = this@PanelService.pullStart()
            override fun pull(fraction: Float) = this@PanelService.pull(fraction)
            override fun pullEnd(open: Boolean) = this@PanelService.pullEnd(open)

            override fun move(x: Float, y: Float) {
                val view = handle ?: return
                if (!floating) {
                    floating = true
                    params.gravity = Gravity.TOP or Gravity.LEFT
                }
                params.x = x.toInt() - params.width / 2
                params.y = y.toInt() - statusBar() - params.height / 2
                windows.updateViewLayout(view, params)
            }

            override fun drop(x: Float, y: Float) {
                val width = resources.displayMetrics.widthPixels.toFloat()
                val height = resources.displayMetrics.heightPixels.toFloat()
                val top = y - statusBar()
                val edge = Geometry.edge(x, top, width, height)
                val along = if (edge == TOP || edge == BOTTOM) x / width else top / height
                prefs.edit().putInt("side", edge).putFloat("hpos", along.coerceIn(0f, 1f)).apply()
                // окно пересоздаём после того, как касание закончилось
                ui.post { showHandle() }
            }

            override fun edit() {
                ui.post { editHandle() }
            }
        })
        windows.addView(view, params)
        handle = view
        // служба могла перезапустить полоску, пока панель открыта
        view.hidden = panel != null
    }

    fun pullStart() {
        pulled = 0f
        open(true)
    }

    fun pull(fraction: Float) {
        pulled = fraction
        panel?.follow(fraction)
    }

    fun pullEnd(open: Boolean) {
        pulled = null
        if (panel != null) {
            panel?.settle(open)
        } else if (!open) {
            // панель ещё не появилась и уже не нужна
            pending = false
            ui.removeCallbacks(withoutGlass)
            handle?.hidden = false
        }
    }

    private fun editHandle() {
        if (editor != null) return
        hide()
        removeHandle()
        val view = HandleEditor(this, Style(this)) {
            editor?.let { windows.removeView(it) }
            editor = null
            showHandle()
        }
        windows.addView(view, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ))
        editor = view
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Settings.canDrawOverlays(this)) showHandle()
    }

    private val ui = Handler(Looper.getMainLooper())
    private var pending = false
    private val withoutGlass = Runnable { attach(null) }

    /** Сначала снимок экрана через Shizuku, потом панель: так она сама в него не попадает. */
    private fun open(pulling: Boolean = false) {
        Log.i("iosctl", "open panel, already=${panel != null}")
        if (panel != null || pending) return
        pending = true
        if (!pulling) pulled = null
        // полоска не должна попасть на снимок
        handle?.hidden = true
        val folder = getExternalFilesDir(null)
        if (Build.VERSION.SDK_INT < 33 || folder == null || !Shell.granted()) return attach(null)
        val file = File(folder, "screen.raw")
        file.delete()
        ui.postDelayed(withoutGlass, 700)
        Shell.run(this, "screencap ${file.absolutePath}") {
            thread {
                val glass = runCatching { Glass.read(file) }.getOrNull()
                file.delete()
                ui.post { attach(glass) }
            }
        }
    }

    private fun attach(glass: Glass?) {
        // опоздавший снимок уже не нужен
        if (!pending) return
        pending = false
        ui.removeCallbacks(withoutGlass)
        val view = PanelView(this) { hide() }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 31) {
            params.fitInsetsTypes = 0
            // со своим снимком системное размытие не нужно
            if (glass == null && windows.isCrossWindowBlurEnabled) {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                params.blurBehindRadius = 90
                view.blurred = true
            }
        }
        view.backdrop = glass
        pulled?.let { view.follow(it) }
        windows.addView(view, params)
        panel = view
        handle?.hidden = true
    }

    private fun hide() {
        pending = false
        ui.removeCallbacks(withoutGlass)
        Log.i("iosctl", "hide panel")
        panel?.let { windows.removeView(it) }
        panel = null
        handle?.hidden = false
        if (outdated) showHandle()
    }

    override fun onDestroy() {
        instance = null
        hide()
        removeHandle()
        editor?.let { windows.removeView(it) }
        editor = null
        super.onDestroy()
    }

    companion object {
        const val OPEN = "open"
        const val EDIT = "handle"
        var instance: PanelService? = null
            private set
        const val LEFT = Geometry.LEFT
        const val RIGHT = Geometry.RIGHT
        const val TOP = Geometry.TOP
        const val BOTTOM = Geometry.BOTTOM
        /** Где на краю стоит середина полоски, в долях длины края. */
        fun position(context: Context, side: Int) =
            prefs(context).getFloat("hpos", if (side == TOP || side == BOTTOM) 0.5f else 0.18f)
        fun side(context: Context) = prefs(context).let {
            it.getInt("side", if (it.getBoolean("left", false)) LEFT else RIGHT)
        }
        fun prefs(context: Context) = context.getSharedPreferences("cc", Context.MODE_PRIVATE)
        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, PanelService::class.java).setAction(action))
        }
    }
}
