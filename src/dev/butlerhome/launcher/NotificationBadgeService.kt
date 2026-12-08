package dev.butlerhome.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArraySet

/** Tracks active unread notification counts per package for launcher app and folder badges. */
internal class NotificationBadgeService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        refreshFromSystem()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshFromSystem()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshFromSystem()
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        refreshFromSystem(rankingMap)
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        updateCounts(emptyMap())
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun refreshFromSystem(rankingMap: RankingMap? = null) {
        val active = try {
            activeNotifications
        } catch (_: SecurityException) {
            return
        } catch (_: RuntimeException) {
            return
        } ?: return
        val map = rankingMap ?: try {
            currentRanking
        } catch (_: RuntimeException) {
            null
        }
        val ranking = Ranking()
        val entries = ArrayList<BadgeNotification>(active.size)
        for (sbn in active) {
            val notification = sbn.notification ?: continue
            val hasRanking = map != null && map.getRanking(sbn.key, ranking)
            val flags = notification.flags
            entries.add(
                BadgeNotification(
                    packageName = sbn.packageName.orEmpty(),
                    isOngoing = sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0,
                    isForegroundService = (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0,
                    isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                    isTransport = notification.category == Notification.CATEGORY_TRANSPORT,
                    canShowBadge = if (hasRanking) ranking.canShowBadge() else true,
                    isSuspended = hasRanking && ranking.isSuspended,
                    isMinImportance =
                        hasRanking && ranking.importance <= NotificationManager.IMPORTANCE_MIN,
                    number = notification.number
                )
            )
        }
        updateCounts(NotificationBadgeCounter.count(entries, excludedPackage = packageName))
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        private val listeners = CopyOnWriteArraySet<() -> Unit>()

        @Volatile
        private var instance: NotificationBadgeService? = null

        @Volatile
        private var counts: Map<String, Int> = emptyMap()

        fun snapshot(): Map<String, Int> = counts

        fun addListener(listener: () -> Unit) {
            listeners.add(listener)
        }

        fun removeListener(listener: () -> Unit) {
            listeners.remove(listener)
        }

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, NotificationBadgeService::class.java)
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager != null) {
                try {
                    if (manager.isNotificationListenerAccessGranted(expected)) return true
                } catch (_: RuntimeException) {
                    // Fall back to secure settings inspection.
                }
            }
            val setting = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val flattened = expected.flattenToString()
            val shortFlattened = expected.flattenToShortString()
            return setting.split(':').any {
                it.equals(flattened, ignoreCase = true) ||
                    it.equals(shortFlattened, ignoreCase = true)
            }
        }

        fun requestRefresh(context: Context) {
            val service = instance
            if (service != null) {
                service.refreshFromSystem()
                return
            }
            if (!isEnabled(context)) {
                updateCounts(emptyMap())
                return
            }
            try {
                requestRebind(ComponentName(context, NotificationBadgeService::class.java))
            } catch (_: RuntimeException) {
                // System will bind when listener access becomes active.
            }
        }

        private fun updateCounts(next: Map<String, Int>) {
            if (counts == next) return
            counts = next
            main.post {
                for (listener in listeners) {
                    listener()
                }
            }
        }
    }
}
