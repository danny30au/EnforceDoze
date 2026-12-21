package com.akylas.enforcedoze

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import java.lang.ref.WeakReference

class NotificationService : NotificationListenerService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return Service.START_STICKY
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = WeakReference(this)
    }

    private fun getMediaNotifications(): List<StatusBarNotification> {
        return try {
            activeNotifications
                ?.filter {
                    it.notification.category == Notification.CATEGORY_TRANSPORT ||
                        it.notification.category == Notification.CATEGORY_SERVICE
                }
                ?.sortedByDescending { it.postTime }
                ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun getPlayingPackageName(callback: (String?) -> Unit?) {
        try {
            val playingPackage = getMediaNotifications()
                .asSequence()
                .firstNotNullOfOrNull { sbn ->
                    val token = BundleCompat.getParcelable(
                        sbn.notification.extras,
                        Notification.EXTRA_MEDIA_SESSION,
                        MediaSession.Token::class.java
                    ) ?: return@firstNotNullOfOrNull null
                    val controller = MediaController(this, token)
                    if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) {
                        sbn.packageName
                    } else {
                        null
                    }
                }
            callback(playingPackage)
        } catch (_: SecurityException) {
            callback(null)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instance = null
    }

    companion object {
        @Volatile
        private var instance: WeakReference<NotificationService>? = null

        @JvmStatic
        fun getInstance(): NotificationService? {
            return instance?.get()
        }
    }
}