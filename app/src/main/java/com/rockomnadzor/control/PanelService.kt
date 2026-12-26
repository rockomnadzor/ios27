package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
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
        if (intent?.action == OPEN) open()
        return START_STICKY
    }

    private fun showHandle() {
        handle?.let { windows.removeView(it); handle = null }
        val prefs = prefs(this)
        if (!prefs.getBoolean("handle", true)) return
        val d = resources.displayMetrics.density
        val left = prefs.getBoolean("left", false)
        val view = Handle(this, left) { open() }
        val params = WindowManager.LayoutParams(
            (18 * d).toInt(), (110 * d).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or if (left) Gravity.START else Gravity.END
        params.y = (90 * d).toInt()
        windows.addView(view, params)
        handle = view
        // служба могла перезапустить ручку, пока панель открыта
        if (panel != null) view.visibility = View.GONE
    }

    private fun open() {
        if (panel != null) return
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
            if (windows.isCrossWindowBlurEnabled) {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                params.blurBehindRadius = 90
                view.blurred = true
            }
        }
        windows.addView(view, params)
        panel = view
        handle?.visibility = View.GONE
    }

    private fun hide() {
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

    /** Полоска у края: потяни к центру экрана. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private class Handle(context: Context, private val left: Boolean, private val open: () -> Unit) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startX = 0f
        private var startY = 0f

        init {
            contentDescription = "Открыть пункт управления"
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val x = if (left) 2 * d else width - 7 * d
            paint.color = 0x55000000
            canvas.drawRoundRect(x - d, 10 * d, x + 6 * d, height - 10 * d, 4 * d, 4 * d, paint)
            paint.color = 0xCCFFFFFF.toInt()
            canvas.drawRoundRect(x, 11 * d, x + 5 * d, height - 11 * d, 3 * d, 3 * d, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                }
                MotionEvent.ACTION_UP -> {
                    val inward = (event.rawX - startX) * if (left) 1 else -1
                    val d = resources.displayMetrics.density
                    // свайп внутрь, вниз или простое нажатие
                    if (inward > 16 * d || event.rawY - startY > 30 * d ||
                        abs(inward) < 8 * d && abs(event.rawY - startY) < 8 * d
                    ) open()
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
