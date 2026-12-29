package com.neitl.launcher.data

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.LruCache
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.neitl.launcher.update.AppUpdater
import java.util.concurrent.Executors

class AppRepository(context: Context) {

    private val appContext = context.applicationContext
    private val isLowRam: Boolean = detectLowRam(appContext)
    private val workerPool = Executors.newFixedThreadPool(if (isLowRam) 1 else 2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    private val iconSizePx: Int = (24f * appContext.resources.displayMetrics.density).toInt().coerceAtLeast(24)

    private val maxCacheBytes: Int = if (isLowRam) 1 * 1024 * 1024 else 4 * 1024 * 1024
    private val iconCache = object : LruCache<String, BitmapDrawable>(maxCacheBytes) {
        override fun sizeOf(key: String, value: BitmapDrawable): Int {
            return value.bitmap?.allocationByteCount?.coerceAtLeast(1) ?: 1024
        }
    }

    @Volatile
    private var cachedApps: List<AppItem> = emptyList()
    @Volatile
    private var cachedOtherLaunchers: Set<String> = emptySet()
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
                appContext,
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
                appContext.unregisterReceiver(pkgReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        listeners.clear()
        iconCache.evictAll()
        workerPool.shutdownNow()
    }

    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            (isLowRam && level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        ) {
            iconCache.evictAll()
        } else {
            iconCache.trimToSize(maxCacheBytes / 2)
        }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun getAllApps(): List<AppItem> = cachedApps

    fun getOtherHomeLaunchers(): Set<String> = cachedOtherLaunchers

    fun getVisibleApps(prefs: Prefs): List<AppItem> =
        cachedApps.filter { !prefs.isPackageBlocked(it.packageName, cachedOtherLaunchers) }

    fun reload() {
        if (workerPool.isShutdown) return
        try {
            workerPool.execute {
                val pm = appContext.packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val leanbackIntent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                }
                val resolved = pm.queryIntentActivities(launcherIntent, 0) +
                    pm.queryIntentActivities(leanbackIntent, 0)
                val myPkg = appContext.packageName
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
                val homeIntent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_HOME)
                }
                val otherHomes = pm.queryIntentActivities(homeIntent, 0)
                    .mapNotNull { it.activityInfo?.packageName }
                    .filter { it != myPkg && it != "com.android.settings" }
                    .toSet()
                cachedOtherLaunchers = otherHomes
                cachedApps = list
                mainHandler.post {
                    listeners.forEach { it() }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun search(query: String, prefs: Prefs, limit: Int = 8): List<AppItem> =
        filterAndRank(getVisibleApps(prefs), query, prefs::getLaunchCount, limit)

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
        if (prefs.isPackageBlocked(packageName, cachedOtherLaunchers)) return false
        val pm = appContext.packageManager
        val intent = pm.getLaunchIntentForPackage(packageName)
            ?: pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (packageName == AppUpdater.PHONE_PACKAGE ||
            packageName == AppUpdater.SMS_PACKAGE ||
            packageName == AppUpdater.CLOCK_PACKAGE
        ) {
            attachSuiteExtras(intent, prefs)
        }
        return try {
            appContext.startActivity(intent)
            prefs.recordLaunch(packageName)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openAppInfo(packageName: String, prefs: Prefs? = null) {
        if (prefs?.isBlockSystemSettingsEnabled() == true) return
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun uninstall(packageName: String, prefs: Prefs? = null) {
        if (prefs?.isBlockSystemSettingsEnabled() == true) return
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun getAppLabel(packageName: String): String {
        cachedApps.firstOrNull { it.packageName == packageName }?.let { return it.label }
        return try {
            val info = appContext.packageManager.getApplicationInfo(packageName, 0)
            appContext.packageManager.getApplicationLabel(info).toString()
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
        if (workerPool.isShutdown) return
        try {
            workerPool.execute {
                val raw = try {
                    appContext.packageManager.getApplicationIcon(packageName)
                } catch (_: Exception) {
                    null
                }
                val scaled = raw?.let { downsampleToBitmapDrawable(it) }
                if (scaled != null) {
                    iconCache.put(packageName, scaled)
                    mainHandler.post {
                        if (imageView.tag == packageName) {
                            imageView.setImageDrawable(scaled)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun downsampleToBitmapDrawable(drawable: Drawable): BitmapDrawable {
        val size = iconSizePx
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return BitmapDrawable(appContext.resources, bmp)
    }

    companion object {
        const val EXTRA_THEME = "com.neitl.EXTRA_THEME"
        const val EXTRA_FONT_SCALE = "com.neitl.EXTRA_FONT_SCALE"
        const val EXTRA_BOLD_TEXT = "com.neitl.EXTRA_BOLD_TEXT"

        fun attachSuiteExtras(intent: Intent, prefs: Prefs) {
            intent.putExtra(EXTRA_THEME, prefs.getThemeId().id)
            intent.putExtra(EXTRA_FONT_SCALE, prefs.getFontScale())
            intent.putExtra(EXTRA_BOLD_TEXT, prefs.isBoldText())
        }
        private const val LOW_RAM_THRESHOLD_BYTES = 1_500_000_000L

        private fun detectLowRam(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            if (am.isLowRamDevice) return true
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            return memInfo.totalMem in 1L..LOW_RAM_THRESHOLD_BYTES
        }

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
