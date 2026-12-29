package com.rockomnadzor.control

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Невидимая полоса поверх строки состояния: свайп сверху открывает нашу панель вместо системной шторки.
 * Обычное окно приложения лежит под строкой состояния, поэтому нужна служба специальных возможностей.
 */
class ShadeService : AccessibilityService() {
    private val manager by lazy { getSystemService(WindowManager::class.java) }
    private var strip: View? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // на экране блокировки наша панель не показывается, поэтому там отдаём всё системе
            if (intent.action == Intent.ACTION_SCREEN_OFF) remove() else add()
        }
    }

    override fun onServiceConnected() {
        instance = this
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        if (Settings.canDrawOverlays(this)) PanelService.start(this)
        add()
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun height(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id != 0) resources.getDimensionPixelSize(id) else 0
        return maxOf(bar, (24 * resources.displayMetrics.density).toInt())
    }

    private fun add() {
        if (strip != null || !Settings.canDrawOverlays(this)) return
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        val view = Strip(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, height(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP
        params.fitInsetsTypes = 0
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        manager.addView(view, params)
        strip = view
    }

    private fun remove() {
        strip?.let { manager.removeView(it) }
        strip = null
    }

    /** Ведёт за пальцем пункт управления или уведомления. */
    @SuppressLint("ClickableViewAccessibility")
    private class Strip(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private var startY = 0f
        private var pulling = false
        /** Жест начат в левой половине: тянем уведомления, в правой — пункт управления. */
        private var notices = false
        private var fraction = 0f
        private var velocity: VelocityTracker? = null

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val down = event.rawY - startY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    notices = event.x < width / 2f
                    pulling = false
                    fraction = 0f
                    velocity?.recycle()
                    velocity = VelocityTracker.obtain()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!pulling && down > 8 * d) {
                        pulling = true
                        PanelService.instance?.pullStart(notices)
                            ?: PanelService.start(context, if (notices) PanelService.NOTICES else PanelService.OPEN)
                    }
                    if (pulling) {
                        fraction = (down / (240 * d)).coerceIn(0f, 1f)
                        PanelService.instance?.pull(fraction)
                    }
                }
            }
            velocity?.addMovement(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (pulling) {
                    velocity?.computeCurrentVelocity(1000)
                    val speed = (velocity?.yVelocity ?: 0f) / d
                    val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                    PanelService.instance?.pullEnd(!cancelled && speed > -400 && (fraction > 0.35f || speed > 400))
                    pulling = false
                }
            }
            return true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        remove()
        runCatching { unregisterReceiver(screen) }
        return super.onUnbind(intent)
    }

    companion object {
        /** Не null, пока служба включена. */
        var instance: ShadeService? = null
            private set
    }
}
