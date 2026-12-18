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

    private fun getNotifications(): List<StatusBarNotification> {
        return try {
            activeNotifications?.sortedBy { it.postTime } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun getPlayingPackageName(callback: (String?) -> Unit?) {
        try {
            val notifications = getNotifications().filter {
                it.notification.category == Notification.CATEGORY_TRANSPORT ||
                    it.notification.category == Notification.CATEGORY_SERVICE
            }
            val notification = notifications.findLast { sbn ->
                BundleCompat.getParcelable(
                    sbn.notification.extras,
                    Notification.EXTRA_MEDIA_SESSION,
                    MediaSession.Token::class.java
                ) != null
            }
            if (notification != null) {
                val token = BundleCompat.getParcelable(
                    notification.notification.extras,
                    Notification.EXTRA_MEDIA_SESSION,
                    MediaSession.Token::class.java
                )
                if (token != null) {
                    val controller = MediaController(this, token)
                    val state = controller.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING) {
                        callback(notification.packageName)
                        return
                    }
                }
            }
            callback(null)
        } catch (_: SecurityException) {
            callback(null)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instance = null
    }

    companion object {
        private var instance: WeakReference<NotificationService>? = null

        @JvmStatic
        fun getInstance(): NotificationService? {
            return instance?.get()
        }
    }
}