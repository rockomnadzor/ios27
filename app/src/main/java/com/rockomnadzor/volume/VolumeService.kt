package com.rockomnadzor.volume

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors

/** Ловит кнопки громкости и показывает свой ползунок вместо системной панели. */
class VolumeService : AccessibilityService() {
    private val ui = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val manager by lazy { getSystemService(WindowManager::class.java) }
    private val prefs by lazy { Prefs(this) }
    private var view: VolumeView? = null
    private val busyCameras = HashSet<String>()
    private val taken = HashSet<Int>()

    private val cameras = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) { busyCameras.remove(cameraId) }
        override fun onCameraUnavailable(cameraId: String) { busyCameras.add(cameraId) }
    }

    private var direction = AudioManager.ADJUST_RAISE
    private val repeat = object : Runnable {
        override fun run() {
            step()
            ui.postDelayed(this, 90)
        }
    }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            view?.sync()
        }
    }

    override fun onServiceConnected() {
        instance = this
        CrashLog.install(this)
        getSystemService(CameraManager::class.java).registerAvailabilityCallback(cameras, ui)
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changes, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(changes, filter)
    }

    /** Когда кнопки лучше отдать системе: спящий экран, камера, входящий вызов, будильник. */
    private fun leaveToSystem(): Boolean {
        if (!getSystemService(PowerManager::class.java).isInteractive) return true
        if (prefs.flag("camera") && busyCameras.isNotEmpty()) return true
        if (audio.mode == AudioManager.MODE_RINGTONE) return true
        return audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
    }

    fun stream() = when (audio.mode) {
        AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_UP) {
            ui.removeCallbacks(repeat)
            // отпускание забираем только вместе с нажатием, которое забрали сами
            return taken.remove(code)
        }
        if (code !in taken && leaveToSystem()) return false
        taken.add(code)
        if (event.repeatCount == 0) {
            direction = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            ui.removeCallbacks(repeat)
            step()
            ui.postDelayed(repeat, 400)
        }
        return true
    }

    private fun step() {
        bump()
        runCatching { audio.adjustStreamVolume(stream(), direction, 0) }
        show()
    }

    private var pending = false
    private val worker by lazy { Executors.newSingleThreadExecutor() }
    private val withoutGlass = Runnable { attach(null) }

    fun show() {
        view?.let {
            it.wake()
            return
        }
        if (pending) return
        pending = true
        if (Build.VERSION.SDK_INT < 30 || !prefs.flag("glass")) return attach(null)
        // снимок делаем до появления ползунка, чтобы он сам в него не попал
        ui.postDelayed(withoutGlass, 300)
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val glass = runCatching {
                        screenshot.hardwareBuffer.use { buffer ->
                            val picture = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)!!
                                .copy(Bitmap.Config.ARGB_8888, false)
                            screen = picture
                            Glass.from(picture)
                        }
                    }.getOrNull()
                    ui.post { attach(glass) }
                }

                override fun onFailure(errorCode: Int) {
                    ui.post { attach(null) }
                }
            })
        }.onFailure { attach(null) }
    }

    private fun attach(glass: Glass?) {
        // опоздавший снимок уже не нужен
        if (!pending) return
        pending = false
        ui.removeCallbacks(withoutGlass)
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val panel = VolumeView(this, prefs, audio, params, glass) { hide() }
        panel.compact()
        manager.addView(panel, params)
        view = panel
        panel.wake()
        if (glass != null && Build.VERSION.SDK_INT >= 34) ui.postDelayed(live, FRAME)
    }

    /** Первый снимок всего экрана: на него накладываются свежие снимки окна под ползунком. */
    @Volatile private var screen: Bitmap? = null

    private val live = Runnable { if (Build.VERSION.SDK_INT >= 34) refresh() }

    /**
     * Обычный снимок экрана захватил бы сам ползунок, поэтому снимаем только окно под ним.
     * Это умеет Android 14 и новее, не чаще трёх раз в секунду.
     */
    @android.annotation.TargetApi(34)
    private fun refresh() {
        val panel = view ?: return
        fun again() {
            if (view === panel) ui.postDelayed(live, FRAME)
        }
        val at = IntArray(2)
        panel.getLocationOnScreen(at)
        val metrics = resources.displayMetrics
        val edge = (38 * metrics.density).toInt()
        val x = if (prefs.store.getBoolean("left", true)) edge else metrics.widthPixels - edge
        val y = (metrics.heightPixels * (prefs.number("y", 18) / 100f) + 80 * metrics.density).toInt()
        val bounds = Rect()
        // самое верхнее окно приложения, лежащее под ползунком
        val under = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }
                .firstOrNull { it.getBoundsInScreen(bounds); bounds.contains(x, y) }
        }.getOrNull() ?: return again()
        under.getBoundsInScreen(bounds)
        val place = Rect(bounds)
        runCatching {
            takeScreenshotOfWindow(under.id, worker, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val glass = runCatching {
                        screenshot.hardwareBuffer.use { buffer ->
                            val part = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)!!
                                .copy(Bitmap.Config.ARGB_8888, false)
                            val frame = screen!!.copy(Bitmap.Config.ARGB_8888, true)
                            Canvas(frame).drawBitmap(part, null, place, null)
                            Glass.from(frame)
                        }
                    }.getOrNull()
                    ui.post {
                        if (view === panel && glass != null) panel.refresh(glass)
                        again()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    ui.post { again() }
                }
            })
        }.onFailure { again() }
    }

    /** Кнопку нажали на краю шкалы: капсула чуть растягивается. */
    private fun bump() {
        val stream = stream()
        val atEnd = if (direction == AudioManager.ADJUST_RAISE) {
            audio.getStreamVolume(stream) >= audio.getStreamMaxVolume(stream)
        } else {
            val low = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
            audio.getStreamVolume(stream) <= low
        }
        if (atEnd) view?.bump(direction == AudioManager.ADJUST_RAISE)
    }

    fun update() {
        view?.let { if (it.parent != null) manager.updateViewLayout(it, it.params) }
    }

    private fun hide() {
        ui.removeCallbacks(live)
        view?.let { manager.removeView(it) }
        view = null
        screen = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // после поворота проще убрать ползунок: при следующем нажатии он встанет по новым размерам
        hide()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // до Android 14 обновлять снимок нечем: после прокрутки убираем его
        if (Build.VERSION.SDK_INT < 34 && event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED &&
            event.packageName != packageName
        ) view?.forget()
    }
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        ui.removeCallbacksAndMessages(null)
        hide()
        runCatching { unregisterReceiver(changes) }
        getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(cameras)
        return super.onUnbind(intent)
    }

    companion object {
        /** Пауза между снимками; чаще раза в 333 мс система не даёт. */
        private const val FRAME = 340L

        /** Нужен экрану настроек для кнопки проверки. */
        var instance: VolumeService? = null
    }
}
