package com.rockomnadzor.control

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import java.io.File
import kotlin.concurrent.thread

/** Показывает поверх приложений пункт управления и уведомления. */
class PanelService : Service() {
    private lateinit var windows: WindowManager
    /** Открытое сейчас окно и какое оно. */
    private var panel: View? = null
    private val sheet get() = panel as Sheet?
    /** Что открывается: уведомления или пункт управления. */
    private var notices = false
    /** Насколько вытянуто окно, пока палец ведёт его сверху; null — палец отпущен. */
    private var pulled: Float? = null
    /** Свайп по уже открытому окну его не трогает. */
    private var ignored = false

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
        // сервис Shizuku поднимаем заранее, чтобы первое открытие не ждало
        if (Shell.granted()) Shell.run(this, "true")
        if (intent?.action == OPEN) show(false)
        if (intent?.action == NOTICES) show(true)
        return START_STICKY
    }

    /** Открывает нужное окно; если открыто другое, меняет его на месте. */
    private fun show(list: Boolean) {
        if (panel != null) {
            if (notices == list) return
            // новый снимок захватил бы старое окно, поэтому фон берём у него
            val glass = sheet?.backdrop
            hide()
            notices = list
            pending = true
            attach(glass)
            return
        }
        if (pending) return
        notices = list
        open()
    }

    fun pullStart(list: Boolean) {
        ignored = panel != null && notices == list
        if (ignored) return
        pulled = 0f
        show(list)
    }

    fun pull(fraction: Float) {
        if (ignored) return
        pulled = fraction
        sheet?.follow(fraction)
    }

    fun pullEnd(open: Boolean) {
        if (ignored) return
        pulled = null
        if (panel != null) {
            sheet?.settle(open)
        } else if (!open) {
            // окно ещё не появилось и уже не нужно
            pending = false
            ui.removeCallbacks(withoutGlass)
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var pending = false
    private val withoutGlass = Runnable { attach(null) }

    /** Сначала снимок экрана через Shizuku, потом окно: так оно само в него не попадает. */
    private fun open() {
        Log.i("iosctl", "open, notices=$notices")
        pending = true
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
        val view: View = if (notices) NoticesView(this) { hide() } else PanelView(this) { hide() }
        val sheet = view as Sheet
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
                sheet.blurred = true
            }
        }
        sheet.backdrop = glass
        pulled?.let { sheet.follow(it) }
        windows.addView(view, params)
        panel = view
    }

    private fun hide() {
        pending = false
        ui.removeCallbacks(withoutGlass)
        Log.i("iosctl", "hide")
        panel?.let { windows.removeView(it) }
        panel = null
    }

    override fun onDestroy() {
        instance = null
        hide()
        super.onDestroy()
    }

    companion object {
        const val OPEN = "open"
        const val NOTICES = "notices"
        var instance: PanelService? = null
            private set
        fun prefs(context: Context) = context.getSharedPreferences("cc", Context.MODE_PRIVATE)
        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, PanelService::class.java).setAction(action))
        }
    }
}
