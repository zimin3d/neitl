package com.neitl.launcher.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import com.neitl.launcher.data.NotifItem
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class NeitlNotificationService : NotificationListenerService() {

    private val labelCache = LruCache<String, String>(64)
    private val bgExecutor = Executors.newSingleThreadScheduledExecutor()
    @Volatile
    private var pendingRefresh: ScheduledFuture<*>? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        scheduleRefresh(delayMs = 0L)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        instanceRef = null
        currentItems = emptyList()
        notifyListeners()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scheduleRefresh(delayMs = DEBOUNCE_MS)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scheduleRefresh(delayMs = DEBOUNCE_MS)
    }

    override fun onDestroy() {
        super.onDestroy()
        pendingRefresh?.cancel(false)
        bgExecutor.shutdownNow()
    }

    private fun scheduleRefresh(delayMs: Long) {
        if (bgExecutor.isShutdown) return
        try {
            pendingRefresh?.cancel(false)
            pendingRefresh = bgExecutor.schedule({ refreshSnapshot() }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
        }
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
            if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            if (sbn.isOngoing && (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) continue

            val extras = notif.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString()?.trim().orEmpty()

            if (title.isEmpty() && text.isEmpty()) continue

            val appName = labelCache.get(sbn.packageName) ?: try {
                val ai = pm.getApplicationInfo(sbn.packageName, 0)
                pm.getApplicationLabel(ai).toString().also { labelCache.put(sbn.packageName, it) }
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
                    isClearable = sbn.isClearable,
                    visibility = notif.visibility
                )
            )
        }
        list.sortByDescending { it.postTime }
        currentItems = list
        notifyListeners()
    }

    companion object {
        private const val DEBOUNCE_MS = 150L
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
            instanceRef?.get()?.scheduleRefresh(delayMs = 0L)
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
