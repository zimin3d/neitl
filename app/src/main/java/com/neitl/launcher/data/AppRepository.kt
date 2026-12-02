package com.neitl.launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.LruCache
import android.widget.ImageView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class AppRepository(private val context: Context) {

    private val executor = Executors.newSingleThreadExecutor()
    private val iconExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    private val iconCache = LruCache<String, Drawable>(150)

    @Volatile
    private var cachedApps: List<AppItem> = emptyList()
    private var receiverRegistered = false

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action
            if (action == Intent.ACTION_PACKAGE_REPLACED ||
                action == Intent.ACTION_PACKAGE_CHANGED ||
                action == Intent.ACTION_PACKAGE_REMOVED
            ) {
                val pkg = intent.data?.schemeSpecificPart
                if (!pkg.isNullOrEmpty()) {
                    iconCache.remove(pkg)
                } else {
                    iconCache.evictAll()
                }
            }
            reload()
        }
    }

    fun start() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(
                context,
                pkgReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        reload()
    }

    fun stop() {
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(pkgReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        listeners.clear()
        executor.shutdownNow()
        iconExecutor.shutdownNow()
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun getAllApps(): List<AppItem> = cachedApps

    fun reload() {
        if (executor.isShutdown) return
        try {
            executor.execute {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolved = pm.queryIntentActivities(intent, 0)
                val myPkg = context.packageName
                val seen = HashSet<String>()
                val list = ArrayList<AppItem>(resolved.size)
                for (ri in resolved) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == myPkg || !seen.add(pkg)) continue
                    val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
                    if (label.isNotEmpty()) {
                        list.add(AppItem(packageName = pkg, label = label))
                    }
                }
                list.sortBy { it.labelLower }
                cachedApps = list
                mainHandler.post {
                    listeners.forEach { it() }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun search(query: String, prefs: Prefs, limit: Int = 8): List<AppItem> =
        filterAndRank(cachedApps, query, prefs::getLaunchCount, limit)

    fun seedDefaultFavorites(prefs: Prefs): List<String> {
        val apps = cachedApps
        if (apps.isEmpty()) return emptyList()
        val preferredHints = listOf(
            "dialer", "contacts", "phone",
            "messaging", "mms", "sms",
            "telegram", "whatsapp",
            "chrome", "browser", "firefox",
            "camera", "gallery", "settings"
        )
        val picked = mutableListOf<String>()
        for (hint in preferredHints) {
            if (picked.size >= 6) break
            val match = apps.firstOrNull { app ->
                app.packageName !in picked &&
                    (app.packageName.lowercase().contains(hint) || app.labelLower.contains(hint))
            }
            if (match != null) picked.add(match.packageName)
        }
        if (picked.size < 6) {
            for (app in apps) {
                if (picked.size >= 6) break
                if (app.packageName !in picked) picked.add(app.packageName)
            }
        }
        prefs.setFavorites(picked)
        return picked
    }

    fun launch(packageName: String, prefs: Prefs): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            prefs.recordLaunch(packageName)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openAppInfo(packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun uninstall(packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun getAppLabel(packageName: String): String {
        cachedApps.firstOrNull { it.packageName == packageName }?.let { return it.label }
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName.substringAfterLast('.')
        }
    }

    fun bindIcon(packageName: String, imageView: ImageView) {
        imageView.tag = packageName
        val cached = iconCache.get(packageName)
        if (cached != null) {
            imageView.setImageDrawable(cached)
            return
        }
        imageView.setImageDrawable(null)
        if (iconExecutor.isShutdown) return
        try {
            iconExecutor.execute {
                val drawable = try {
                    context.packageManager.getApplicationIcon(packageName)
                } catch (_: Exception) {
                    null
                }
                if (drawable != null) {
                    iconCache.put(packageName, drawable)
                    mainHandler.post {
                        if (imageView.tag == packageName) {
                            imageView.setImageDrawable(drawable)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        fun filterAndRank(
            apps: List<AppItem>,
            query: String,
            launchCountProvider: (String) -> Int,
            limit: Int = 8
        ): List<AppItem> {
            val q = query.trim().lowercase()
            if (q.isEmpty() || limit <= 0) return emptyList()
            val starts = mutableListOf<AppItem>()
            val contains = mutableListOf<AppItem>()
            for (app in apps) {
                when {
                    app.labelLower.startsWith(q) -> starts.add(app)
                    app.labelLower.contains(q) || app.packageName.lowercase().contains(q) -> contains.add(app)
                }
            }
            starts.sortByDescending { launchCountProvider(it.packageName) }
            contains.sortByDescending { launchCountProvider(it.packageName) }
            return (starts + contains).take(limit)
        }
    }
}
