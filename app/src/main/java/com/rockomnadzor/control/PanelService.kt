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
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

/** Держит ручку у края экрана и показывает панель поверх приложений. */
class PanelService : Service() {
    private lateinit var windows: WindowManager
    private var panel: PanelView? = null
    private var handle: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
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
        showHandle()
        // сервис Shizuku поднимаем заранее, чтобы первое открытие не ждало
        if (Shell.granted()) Shell.run(this, "true")
        if (intent?.action == OPEN) open()
        return START_STICKY
    }

    private fun showHandle() {
        handle?.let { windows.removeView(it); handle = null }
        val prefs = prefs(this)
        if (!prefs.getBoolean("handle", true)) return
        val d = resources.displayMetrics.density
        val left = prefs.getBoolean("left", false)
        val params = WindowManager.LayoutParams(
            (30 * d).toInt(), (130 * d).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or if (left) Gravity.START else Gravity.END
        // в горизонтальном режиме экран ниже, ручка не должна уехать за край
        val lowest = (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0)
        params.y = prefs.getInt("y", (90 * d).toInt()).coerceIn(0, lowest)
        val view = Handle(this, left, { open() }) { view, dy, done ->
            // долгое нажатие и перетаскивание меняют высоту ручки
            params.y = (params.y + dy).coerceIn(0, resources.displayMetrics.heightPixels - params.height)
            windows.updateViewLayout(view, params)
            if (done) prefs.edit().putInt("y", params.y).apply()
        }
        windows.addView(view, params)
        handle = view
        // служба могла перезапустить ручку, пока панель открыта
        if (panel != null) view.visibility = View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Settings.canDrawOverlays(this)) showHandle()
    }

    private val ui = Handler(Looper.getMainLooper())
    private var pending = false
    private val withoutGlass = Runnable { attach(null) }

    /** Сначала снимок экрана через Shizuku, потом панель: так она сама в него не попадает. */
    private fun open() {
        Log.i("iosctl", "open panel, already=${panel != null}")
        if (panel != null || pending) return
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
        windows.addView(view, params)
        panel = view
        handle?.visibility = View.GONE
    }

    private fun hide() {
        pending = false
        ui.removeCallbacks(withoutGlass)
        Log.i("iosctl", "hide panel")
        panel?.let { windows.removeView(it) }
        panel = null
        handle?.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        hide()
        handle?.let { windows.removeView(it) }
        handle = null
        super.onDestroy()
    }

    /** Полоска у края: нажми или потяни к центру экрана. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private class Handle(
        context: Context,
        private val left: Boolean,
        private val open: () -> Unit,
        private val move: (View, Int, Boolean) -> Unit,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = resources.displayMetrics.density
        private var startX = 0f
        private var startY = 0f
        private var lastY = 0f
        private var moving = false
        private var opened = false
        private val hold = Runnable {
            moving = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }

        init {
            contentDescription = "Открыть пункт управления"
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            // иначе при управлении жестами свайп от края уходит системе как «Назад»
            if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
        }

        override fun onDraw(canvas: Canvas) {
            val wide = if (moving) 10 else 6
            val x = if (left) 2 * d else width - (wide + 2) * d
            paint.color = 0x55000000
            canvas.drawRoundRect(x - d, 12 * d, x + (wide + 1) * d, height - 12 * d, 5 * d, 5 * d, paint)
            paint.color = 0xD9FFFFFF.toInt()
            canvas.drawRoundRect(x, 13 * d, x + wide * d, height - 13 * d, 4 * d, 4 * d, paint)
        }

        private fun trigger() {
            if (opened) return
            opened = true
            removeCallbacks(hold)
            open()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val dx = (event.rawX - startX) * if (left) 1 else -1
            val dy = event.rawY - startY
            if (event.actionMasked != MotionEvent.ACTION_MOVE) Log.i("iosctl", "handle $event".take(120))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    lastY = startY
                    moving = false
                    opened = false
                    postDelayed(hold, 450)
                }
                MotionEvent.ACTION_MOVE -> if (moving) {
                    move(this, (event.rawY - lastY).toInt(), false)
                    lastY = event.rawY
                } else {
                    if (abs(dx) > 8 * d || abs(dy) > 8 * d) removeCallbacks(hold)
                    // открываем сразу, не дожидаясь, пока палец отпустят
                    if (dx > 10 * d || dy > 30 * d) trigger()
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(hold)
                    if (moving) move(this, 0, true) else if (abs(dx) < 8 * d && abs(dy) < 8 * d) trigger()
                    moving = false
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    moving = false
                    invalidate()
                }
            }
            return true
        }
    }

    companion object {
        const val OPEN = "open"
        fun prefs(context: Context) = context.getSharedPreferences("cc", Context.MODE_PRIVATE)
        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, PanelService::class.java).setAction(action))
        }
    }
}
