package com.rockomnadzor.control

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService

/** Нужен только для доступа к тому, что сейчас играет. Уведомления не читаются. */
class MediaListener : NotificationListenerService()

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
