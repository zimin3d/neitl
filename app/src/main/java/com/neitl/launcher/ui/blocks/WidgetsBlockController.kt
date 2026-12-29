package com.neitl.launcher.ui.blocks

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.Intent
import android.graphics.Typeface
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.neitl.launcher.R
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.data.WidgetEntry
import com.neitl.launcher.ui.MasterPasswordDialog
import com.neitl.launcher.ui.ThemeManager
import java.util.Locale

class WidgetsBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val ruLocale: Locale,
    private val isTwoColumnProvider: () -> Boolean,
    private val feedHPadDpProvider: () -> Int = { 16 }
) {
    private val appWidgetManager: AppWidgetManager by lazy { AppWidgetManager.getInstance(ui.activity) }
    private val appWidgetHost: AppWidgetHost by lazy { AppWidgetHost(ui.activity, APPWIDGET_HOST_ID) }
    private var widgetHostListening = false
    private var pendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private var widgetsContainer: LinearLayout? = null
    private val hostViewCache = mutableMapOf<Int, AppWidgetHostView>()
    private var lastRenderedSig: String = ""

    private data class WidgetDragToken(val widgetId: Int)

    fun ensureListening() {
        val hasWidgets = prefs.getWidgets().isNotEmpty()
        if (hasWidgets && !widgetHostListening) {
            try {
                appWidgetHost.startListening()
                widgetHostListening = true
            } catch (_: Exception) {
            }
        }
    }

    fun stopListening() {
        if (widgetHostListening) {
            try {
                appWidgetHost.stopListening()
            } catch (_: Exception) {
            }
            widgetHostListening = false
        }
    }

    fun clearViews() {
        // Detach cached hostViews cleanly before parent container is discarded so they can be reused
        hostViewCache.values.forEach { hv ->
            (hv.parent as? ViewGroup)?.removeView(hv)
        }
        widgetsContainer = null
        lastRenderedSig = ""
    }

    fun onDestroy() {
        stopListening()
        hostViewCache.clear()
        widgetsContainer = null
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode == REQ_BIND_WIDGET) {
            val widgetId = data?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                pendingBindWidgetId
            ) ?: pendingBindWidgetId
            pendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            if (resultCode == Activity.RESULT_OK && widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                configureOrSaveWidget(widgetId)
            } else if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                appWidgetHost.deleteAppWidgetId(widgetId)
            }
            return true
        } else if (requestCode == REQ_CREATE_WIDGET) {
            val widgetId = data?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                pendingBindWidgetId
            ) ?: pendingBindWidgetId
            pendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            if (resultCode == Activity.RESULT_OK && widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                saveNewWidget(widgetId)
            } else if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                appWidgetHost.deleteAppWidgetId(widgetId)
            }
            return true
        }
        return false
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }
        val (hdr, hdrTitle) = ui.makeSectionHeaderPair("ВИДЖЕТЫ", "+виджет") {
            MasterPasswordDialog.requireAuth(ctx, prefs, "Виджеты") {
                launchWidgetPicker()
            }
        }
        root.addView(hdr)
        widgetsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(widgetsContainer)
        ui.bindCollapsibleDraggableHeader(hdrTitle, root, widgetsContainer!!, BlockType.WIDGETS) {
            "ВИДЖЕТЫ"
        }
        return root
    }

    fun update(force: Boolean = false) {
        val container = widgetsContainer ?: return
        val ctx = ui.activity
        val entries = prefs.getWidgets()
        val w = ctx.resources.configuration.screenWidthDp
        val hPad = feedHPadDpProvider()
        val approxWidthDp = if (isTwoColumnProvider()) {
            ((w - 2 * hPad - 24) / 2) - 16
        } else {
            w - 2 * hPad - 24
        }.coerceAtLeast(240)

        val sig = "${ui.theme.id.id}|$approxWidthDp|${entries.joinToString(",") { "${it.appWidgetId}:${it.heightDp}" }}"
        if (!force && sig == lastRenderedSig && container.childCount > 0) {
            return
        }
        lastRenderedSig = sig

        // Detach cached views before clearing container so they are preserved, not destroyed
        hostViewCache.values.forEach { hv ->
            (hv.parent as? ViewGroup)?.removeView(hv)
        }
        container.removeAllViews()

        if (entries.isEmpty()) {
            hostViewCache.clear()
            container.addView(ui.makeMutedLine("нажмите [+виджет] чтобы добавить виджет Android"))
            return
        }

        val validEntries = mutableListOf<WidgetEntry>()
        val activeIds = HashSet<Int>(entries.size)

        entries.forEach { entry ->
            val info = appWidgetManager.getAppWidgetInfo(entry.appWidgetId)
            if (info == null) {
                hostViewCache.remove(entry.appWidgetId)
                try {
                    appWidgetHost.deleteAppWidgetId(entry.appWidgetId)
                } catch (_: Exception) {
                }
                return@forEach
            }
            validEntries.add(entry)
            activeIds.add(entry.appWidgetId)

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = ui.inputBg()
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = ui.dp(8)
                layoutParams = lp
            }

            val bar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(10), 0, ui.dp(2), 0)
            }

            val title = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = "⠿ ${info.loadLabel(ctx.packageManager).uppercase(ruLocale)}"
                setTextColor(ui.color(R.color.text_muted))
                minHeight = ui.dp(40)
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnLongClickListener {
                    if (prefs.hasMasterPassword()) return@setOnLongClickListener false
                    card.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    card.alpha = 0.35f
                    val clip = ClipData.newPlainText("neitl_widget", entry.appWidgetId.toString())
                    card.startDragAndDrop(
                        clip,
                        View.DragShadowBuilder(card),
                        WidgetDragToken(entry.appWidgetId),
                        0
                    )
                    true
                }
            }

            card.setOnDragListener { v, event ->
                val dragged = event.localState as? WidgetDragToken ?: return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        if (dragged.widgetId != entry.appWidgetId) {
                            v.setBackgroundColor(ui.theme.dropHighlight)
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> {
                        v.background = ui.inputBg()
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        v.background = ui.inputBg()
                        if (dragged.widgetId != entry.appWidgetId) {
                            val list = prefs.getWidgets().toMutableList()
                            val from = list.indexOfFirst { it.appWidgetId == dragged.widgetId }
                            val to = list.indexOfFirst { it.appWidgetId == entry.appWidgetId }
                            if (from >= 0 && to >= 0) {
                                val moved = list.removeAt(from)
                                list.add(to, moved)
                                prefs.saveWidgets(list)
                                update(force = true)
                            }
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        v.background = ui.inputBg()
                        v.alpha = 1f
                        true
                    }
                    else -> true
                }
            }

            val btnShorter = ui.makeInlineAction("-", "Уменьшить высоту виджета") {
                MasterPasswordDialog.requireAuth(ctx, prefs, "Виджеты") {
                    val updated = prefs.getWidgets().map {
                        if (it.appWidgetId == entry.appWidgetId) {
                            it.copy(heightDp = (it.heightDp - 40).coerceAtLeast(90))
                        } else it
                    }
                    prefs.saveWidgets(updated)
                    update(force = true)
                }
            }

            val btnTaller = ui.makeInlineAction("+", "Увеличить высоту виджета") {
                MasterPasswordDialog.requireAuth(ctx, prefs, "Виджеты") {
                    val updated = prefs.getWidgets().map {
                        if (it.appWidgetId == entry.appWidgetId) {
                            it.copy(heightDp = (it.heightDp + 40).coerceAtMost(460))
                        } else it
                    }
                    prefs.saveWidgets(updated)
                    update(force = true)
                }
            }

            val btnRemove = ui.makeInlineAction("×", "Удалить виджет") {
                MasterPasswordDialog.requireAuth(ctx, prefs, "Удалить виджет") {
                    hostViewCache.remove(entry.appWidgetId)
                    try {
                        appWidgetHost.deleteAppWidgetId(entry.appWidgetId)
                    } catch (_: Exception) {
                    }
                    prefs.saveWidgets(prefs.getWidgets().filterNot { it.appWidgetId == entry.appWidgetId })
                    update(force = true)
                }
            }

            bar.addView(title)
            bar.addView(btnShorter)
            bar.addView(btnTaller)
            bar.addView(btnRemove)
            card.addView(bar)

            try {
                val hostView = hostViewCache.getOrPut(entry.appWidgetId) {
                    appWidgetHost.createView(ctx.applicationContext, entry.appWidgetId, info).also {
                        it.setAppWidget(entry.appWidgetId, info)
                    }
                }
                (hostView.parent as? ViewGroup)?.removeView(hostView)
                @Suppress("DEPRECATION")
                hostView.updateAppWidgetSize(
                    null,
                    approxWidthDp,
                    entry.heightDp,
                    approxWidthDp,
                    entry.heightDp
                )
                hostView.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ui.dp(entry.heightDp)
                )
                card.addView(hostView)
            } catch (_: Exception) {
                hostViewCache.remove(entry.appWidgetId)
                card.addView(ui.makeMutedLine("ошибка загрузки виджета"))
            }

            container.addView(card)
        }

        // Prune any stale cached views
        val stale = hostViewCache.keys.filter { it !in activeIds }
        stale.forEach { hostViewCache.remove(it) }

        if (validEntries.size != entries.size) {
            prefs.saveWidgets(validEntries)
        }
    }

    private fun launchWidgetPicker() {
        val ctx = ui.activity
        val providers = try {
            appWidgetManager.installedProviders.filter { info ->
                !prefs.isPackageBlocked(info.provider.packageName, appRepo.getOtherHomeLaunchers())
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (providers.isEmpty()) {
            Toast.makeText(ctx, "Доступных виджетов не найдено", Toast.LENGTH_SHORT).show()
            return
        }

        val sorted = providers.sortedBy {
            val appName = appRepo.getAppLabel(it.provider.packageName)
            val wLabel = it.loadLabel(ctx.packageManager).orEmpty()
            "$appName $wLabel".lowercase(ruLocale)
        }
        val items = sorted.map { info ->
            val appName = appRepo.getAppLabel(info.provider.packageName)
            val wLabel = info.loadLabel(ctx.packageManager).orEmpty().trim()
            if (wLabel.isEmpty() || wLabel.equals(appName, ignoreCase = true)) {
                appName
            } else {
                "$appName · $wLabel"
            }
        }.toTypedArray()

        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("Выбор виджета (${sorted.size})")
            .setItems(items) { _, which ->
                val chosen = sorted[which]
                val widgetId = appWidgetHost.allocateAppWidgetId()
                val bound = try {
                    appWidgetManager.bindAppWidgetIdIfAllowed(widgetId, chosen.provider)
                } catch (_: Exception) {
                    false
                }
                if (bound) {
                    configureOrSaveWidget(widgetId)
                } else {
                    pendingBindWidgetId = widgetId
                    val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, chosen.provider)
                    }
                    try {
                        @Suppress("DEPRECATION")
                        ctx.startActivityForResult(bindIntent, REQ_BIND_WIDGET)
                    } catch (_: Exception) {
                        pendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                        appWidgetHost.deleteAppWidgetId(widgetId)
                        Toast.makeText(ctx, "Система запретила привязку виджета", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun configureOrSaveWidget(widgetId: Int) {
        val info = appWidgetManager.getAppWidgetInfo(widgetId)
        if (info?.configure != null) {
            pendingBindWidgetId = widgetId
            try {
                appWidgetHost.startAppWidgetConfigureActivityForResult(
                    ui.activity,
                    widgetId,
                    0,
                    REQ_CREATE_WIDGET,
                    null
                )
            } catch (_: Exception) {
                pendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                saveNewWidget(widgetId)
            }
        } else {
            saveNewWidget(widgetId)
        }
    }

    private fun saveNewWidget(widgetId: Int) {
        val info = appWidgetManager.getAppWidgetInfo(widgetId)
        val defaultH = ((info?.minHeight ?: ui.dp(160)) / ui.activity.resources.displayMetrics.density)
            .toInt()
            .coerceIn(120, 320)
        val updated = prefs.getWidgets() + WidgetEntry(appWidgetId = widgetId, heightDp = defaultH)
        prefs.saveWidgets(updated)
        ensureListening()
        update(force = true)
    }

    companion object {
        const val REQ_BIND_WIDGET = 103
        const val REQ_CREATE_WIDGET = 104
        private const val APPWIDGET_HOST_ID = 2048
    }
}
