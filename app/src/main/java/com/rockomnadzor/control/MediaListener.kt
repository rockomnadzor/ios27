package com.rockomnadzor.control

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Даёт список уведомлений и то, что сейчас играет. Ничего из этого не сохраняется и никуда не уходит. */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        changed?.invoke()
    }

    override fun onListenerDisconnected() {
        instance = null
        changed?.invoke()
    }

    override fun onNotificationPosted(source: StatusBarNotification?) {
        changed?.invoke()
    }

    override fun onNotificationRemoved(source: StatusBarNotification?) {
        changed?.invoke()
    }

    companion object {
        /** Не null, пока система держит службу подключённой. */
        var instance: MediaListener? = null
            private set
        /** Открытый список уведомлений подписывается сюда; вызывается в главном потоке. */
        var changed: (() -> Unit)? = null
    }
}

class NowPlaying(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean) {
    companion object {
        private fun controller(context: Context): MediaController? = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, MediaListener::class.java)).firstOrNull()
        }.getOrNull()

        fun read(context: Context): NowPlaying? {
            val player = controller(context) ?: return null
            val meta = player.metadata ?: return null
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
            return NowPlaying(
                title,
                meta.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART),
                player.playbackState?.state == PlaybackState.STATE_PLAYING,
            )
        }
    }
}
