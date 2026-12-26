package com.rockomnadzor.island

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Читает плееры и уведомления. */
class Listener : NotificationListenerService() {
    private val ui = Handler(Looper.getMainLooper())
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val me by lazy { ComponentName(this, Listener::class.java) }
    private var controllers: List<MediaController> = emptyList()
    private var lastPlaying = 0L
    private val shown = HashMap<String, String>()

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = media()
        override fun onMetadataChanged(metadata: MediaMetadata?) = media()
        override fun onSessionDestroyed() = watch(sessions.getActiveSessions(me))
    }
    private val active = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }
    private val expire = Runnable { media() }

    override fun onListenerConnected() {
        runCatching {
            sessions.addOnActiveSessionsChangedListener(active, me, ui)
            watch(sessions.getActiveSessions(me))
            activeNotifications.forEach { live(it) }
        }
    }

    override fun onListenerDisconnected() {
        runCatching { sessions.removeOnActiveSessionsChangedListener(active) }
        watch(emptyList())
        Hub.live = null
        Hub.update()
    }

    private fun watch(list: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = list
        controllers.forEach { it.registerCallback(callback, ui) }
        media()
    }

    private fun playing(c: MediaController) = c.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun media() {
        ui.removeCallbacks(expire)
        val now = SystemClock.elapsedRealtime()
        val controller = controllers.firstOrNull { playing(it) }
            ?: controllers.firstOrNull { it.packageName == Hub.media?.controller?.packageName }
        val metadata = controller?.metadata
        val playing = controller != null && playing(controller)
        if (playing) lastPlaying = now
        // после паузы остров ещё минуту держит плеер, потом убирает
        if (controller == null || metadata == null || (!playing && now - lastPlaying > PAUSE)) {
            Hub.media = null
        } else {
            val state = controller.playbackState
            val art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            Hub.media = Hub.Media(
                controller,
                (metadata.getText(MediaMetadata.METADATA_KEY_TITLE)
                    ?: metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "Без названия").toString(),
                (metadata.getText(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "").toString(),
                art,
                color(art),
                playing,
                metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                state?.position ?: 0,
                state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: now,
                state?.playbackSpeed ?: 1f,
            )
            if (!playing) ui.postDelayed(expire, PAUSE - (now - lastPlaying) + 100)
        }
        Hub.update()
    }

    /** Средний цвет обложки, осветлённый, чтобы читался на чёрном. */
    private fun color(art: Bitmap?): Int {
        if (art == null) return 0xFF34C759.toInt()
        return runCatching {
            val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
            val pixel = Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(pixel, hsv)
            hsv[1] = (hsv[1] * 1.3f).coerceAtMost(0.85f)
            hsv[2] = maxOf(hsv[2], 0.85f)
            Color.HSVToColor(hsv)
        }.getOrDefault(0xFF34C759.toInt())
    }

    /** true, если это таймер или звонок. */
    private fun live(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (!sbn.isOngoing) return false
        val call = n.category == Notification.CATEGORY_CALL
        val chronometer = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        if (!call && !chronometer) return false
        if (sbn.packageName == packageName) return false
        val down = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        Hub.live = Hub.Live(
            sbn.key,
            (n.extras.getCharSequence(Notification.EXTRA_TITLE) ?: if (call) "Звонок" else "Таймер").toString(),
            if (chronometer) n.`when` else 0L,
            down, call, n.contentIntent,
        )
        Hub.update()
        return true
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (live(sbn)) return
        val n = sbn.notification
        if (sbn.isOngoing || sbn.packageName == packageName) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return
        // тихие уведомления и режим «Не беспокоить» остров не тревожат
        val ranking = Ranking()
        if (currentRanking.getRanking(sbn.key, ranking)) {
            if (ranking.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            if (!ranking.matchesInterruptionFilter()) return
        }
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val again = shown.put(sbn.key, "$title\n$text")
        if (again == "$title\n$text") return
        if (again != null && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return
        val icon = runCatching {
            val drawable = n.getLargeIcon()?.loadDrawable(this) ?: packageManager.getApplicationIcon(sbn.packageName)
            bitmap(drawable)
        }.getOrNull() ?: runCatching {
            bitmap(n.smallIcon.loadDrawable(this)!!.mutate().apply { setTint(Color.WHITE) })
        }.getOrNull()
        Hub.alert?.invoke(Hub.Alert(Hub.Kind.NOTE, title, text, icon, n.contentIntent))
    }

    private fun bitmap(drawable: android.graphics.drawable.Drawable): Bitmap {
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 128, 128)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        shown.remove(sbn.key)
        if (Hub.live?.key == sbn.key) {
            Hub.live = null
            Hub.update()
        }
    }

    private companion object {
        const val PAUSE = 60_000L
    }
}
