package com.rockomnadzor.island

import android.app.PendingIntent
import android.graphics.Bitmap
import android.media.session.MediaController
import android.os.SystemClock

/** Всё, что остров сейчас может показать. Наполняют службы, читает вид. */
object Hub {
    class Media(
        val controller: MediaController,
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val color: Int,
        val playing: Boolean,
        val duration: Long,
        private val position: Long,
        private val updated: Long,
        private val speed: Float,
    ) {
        fun now(): Long {
            val passed = if (playing) ((SystemClock.elapsedRealtime() - updated) * speed).toLong() else 0L
            val value = (position + passed).coerceAtLeast(0)
            return if (duration > 0) value.coerceAtMost(duration) else value
        }
    }

    /** Таймер, секундомер или идущий звонок из постоянного уведомления. */
    class Live(
        val key: String,
        val title: String,
        val time: Long,
        val countDown: Boolean,
        val call: Boolean,
        val intent: PendingIntent?,
    )

    enum class Kind { NOTE, CHARGE, RINGER }

    class Alert(
        val kind: Kind,
        val title: String,
        val text: String = "",
        val icon: Bitmap? = null,
        val intent: PendingIntent? = null,
        val value: Int = 0,
    )

    var media: Media? = null
    var live: Live? = null
    var torch = false
    var changed: (() -> Unit)? = null
    var alert: ((Alert) -> Unit)? = null

    fun update() {
        changed?.invoke()
    }
}
