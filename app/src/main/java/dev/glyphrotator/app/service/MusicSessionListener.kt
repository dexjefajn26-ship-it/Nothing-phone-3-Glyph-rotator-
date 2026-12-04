package dev.glyphrotator.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Listens for new notifications and tells [NotificationFlash] about each one, so the carousel
 * steps aside while the system draws its own notification animation on the Matrix and the two
 * images don't overlap.
 *
 * The class keeps its old name on purpose: Android stores the "Notification access" grant by
 * component name, and renaming the class would silently revoke it.
 */
class MusicSessionListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        if (isSilent(notification)) return
        NotificationFlash.trigger()
    }

    /**
     * Ongoing notifications (our own foreground service notice, media players, downloads...)
     * and group summaries don't light up the Matrix, so stepping aside for them would only
     * leave the carousel dark for no reason.
     */
    private fun isSilent(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == packageName) return true
        if (sbn.isOngoing) return true
        val flags = sbn.notification.flags
        return flags and Notification.FLAG_GROUP_SUMMARY != 0
    }
}
