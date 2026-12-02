package com.neitl.launcher.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.neitl.launcher.data.NotifItem
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet

class NeitlNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        refreshSnapshot()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instanceRef = null
        currentItems = emptyList()
        notifyListeners()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshSnapshot()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshSnapshot()
    }

    private fun refreshSnapshot() {
        val active = try {
            activeNotifications
        } catch (_: Exception) {
            null
        } ?: return

        val pm = packageManager
        val list = ArrayList<NotifItem>()
        for (sbn in active) {
            if (sbn.packageName == packageName) continue
            val notif = sbn.notification ?: continue
            // Skip group summary duplicates and low-priority ongoing system clutter
            if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            if (sbn.isOngoing && (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) continue

            val extras = notif.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString()?.trim().orEmpty()

            if (title.isEmpty() && text.isEmpty()) continue

            val appName = try {
                val ai = pm.getApplicationInfo(sbn.packageName, 0)
                pm.getApplicationLabel(ai).toString()
            } catch (_: Exception) {
                sbn.packageName.substringAfterLast('.')
            }

            list.add(
                NotifItem(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appName = appName,
                    title = title,
                    text = text,
                    postTime = sbn.postTime,
                    contentIntent = notif.contentIntent,
                    isClearable = sbn.isClearable
                )
            )
        }
        list.sortByDescending { it.postTime }
        currentItems = list
        notifyListeners()
    }

    companion object {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val listeners = CopyOnWriteArraySet<(List<NotifItem>) -> Unit>()

        @Volatile
        private var instanceRef: WeakReference<NeitlNotificationService>? = null

        @Volatile
        var currentItems: List<NotifItem> = emptyList()
            private set

        fun isPermissionGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val expected = ComponentName(context, NeitlNotificationService::class.java).flattenToString()
            return flat.split(":").any { it.equals(expected, ignoreCase = true) }
        }

        fun addListener(listener: (List<NotifItem>) -> Unit) {
            listeners.add(listener)
            listener(currentItems)
        }

        fun removeListener(listener: (List<NotifItem>) -> Unit) {
            listeners.remove(listener)
        }

        fun requestRefresh() {
            instanceRef?.get()?.refreshSnapshot()
        }

        fun dismiss(key: String) {
            try {
                instanceRef?.get()?.cancelNotification(key)
            } catch (_: Exception) {
            }
        }

        private fun notifyListeners() {
            val snapshot = currentItems
            mainHandler.post {
                listeners.forEach { it(snapshot) }
            }
        }
    }
}
