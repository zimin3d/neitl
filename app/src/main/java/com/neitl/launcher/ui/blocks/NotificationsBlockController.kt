package com.neitl.launcher.ui.blocks

import android.content.Intent
import android.graphics.Typeface
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.neitl.launcher.R
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.NotifItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.service.NeitlNotificationService
import com.neitl.launcher.ui.ThemeManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationsBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val ruLocale: Locale,
    private val timeFmt: SimpleDateFormat
) {
    private var notifHeaderCount: TextView? = null
    private var notifClearAllBtn: TextView? = null
    private var notifContainer: LinearLayout? = null
    private var notifExpanded = false
    private var latestNotifications: List<NotifItem> = emptyList()

    fun onNotificationsUpdated(items: List<NotifItem>) {
        latestNotifications = items
        update()
    }

    fun clearViews() {
        notifHeaderCount = null
        notifClearAllBtn = null
        notifContainer = null
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(6))
        }

        notifHeaderCount = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            text = ctx.getString(R.string.section_notifications)
            setTextColor(ui.color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        notifClearAllBtn = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "[очистить]"
            contentDescription = "Очистить все уведомления"
            gravity = Gravity.CENTER
            minHeight = ui.dp(44)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(2), ui.dp(4))
            background = ui.rowBg()
            isFocusable = true
            setTextColor(ui.color(R.color.text_muted))
            visibility = View.GONE
            setOnClickListener {
                latestNotifications.filter { it.isClearable }.forEach {
                    NeitlNotificationService.dismiss(it.key)
                }
            }
        }

        header.addView(notifHeaderCount)
        header.addView(notifClearAllBtn)

        notifContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        root.addView(header)
        root.addView(notifContainer)
        ui.bindCollapsibleDraggableHeader(notifHeaderCount!!, root, notifContainer!!, BlockType.NOTIFICATIONS) {
            val count = latestNotifications.size
            if (count == 0) ctx.getString(R.string.section_notifications)
            else "${ctx.getString(R.string.section_notifications)} ($count)"
        }
        return root
    }

    fun update() {
        val container = notifContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()

        val chevron = if (prefs.isBlockCollapsed(BlockType.NOTIFICATIONS)) "▸" else "▾"
        if (!NeitlNotificationService.isPermissionGranted(ctx)) {
            notifHeaderCount?.text = "$chevron ${ctx.getString(R.string.section_notifications)}"
            notifClearAllBtn?.visibility = View.GONE
            val prompt = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12.5f
                text = ctx.getString(R.string.grant_notifications)
                setTextColor(ui.color(R.color.accent_amber))
                setPadding(0, ui.dp(4), 0, ui.dp(4))
                setOnClickListener {
                    if (prefs.isBlockSystemSettingsEnabled()) {
                        Toast.makeText(ctx, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    try {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
            container.addView(prompt)
            ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
            return
        }

        val items = latestNotifications
        notifHeaderCount?.text = if (items.isEmpty()) {
            "$chevron ${ctx.getString(R.string.section_notifications)}"
        } else {
            "$chevron ${ctx.getString(R.string.section_notifications)} (${items.size})"
        }
        notifClearAllBtn?.visibility = if (items.any { it.isClearable }) View.VISIBLE else View.GONE

        if (items.isEmpty()) {
            container.addView(ui.makeMutedLine(ctx.getString(R.string.no_notifications)))
            ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
            return
        }

        val limit = if (notifExpanded) items.size else 5
        items.take(limit).forEach { n ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                background = ui.rowBg()
                isFocusable = true
                setPadding(0, ui.dp(5), 0, ui.dp(5))
                setOnClickListener {
                    if (prefs.isPackageBlocked(n.packageName, appRepo.getOtherHomeLaunchers())) {
                        Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    try {
                        if (n.contentIntent != null) {
                            n.contentIntent.send()
                        } else {
                            appRepo.launch(n.packageName, prefs)
                        }
                    } catch (_: Exception) {
                        appRepo.launch(n.packageName, prefs)
                    }
                }
            }

            val body = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val meta = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                text = "${n.appName.uppercase(ruLocale)} · ${timeFmt.format(Date(n.postTime))}"
                setTextColor(ui.color(R.color.text_muted))
            }

            val headline = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = n.title.ifEmpty { n.text }
                setTextColor(ui.color(R.color.text_primary))
            }

            body.addView(meta)
            body.addView(headline)

            if (n.title.isNotEmpty() && n.text.isNotEmpty()) {
                val snippet = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 12f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    text = n.text
                    setTextColor(ui.color(R.color.text_secondary))
                }
                body.addView(snippet)
            }

            row.addView(body)

            if (n.isClearable) {
                val close = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 16f
                    text = "×"
                    contentDescription = "Закрыть уведомление"
                    gravity = Gravity.CENTER
                    minWidth = ui.dp(48)
                    minHeight = ui.dp(48)
                    background = ui.rowBg()
                    setTextColor(ui.color(R.color.text_muted))
                    setOnClickListener { NeitlNotificationService.dismiss(n.key) }
                }
                row.addView(close)
            }

            container.addView(row)
        }

        if (items.size > 5) {
            val toggle = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = if (notifExpanded) "[свернуть]" else "[ещё ${items.size - 5}...]"
                setTextColor(ui.color(R.color.text_secondary))
                setPadding(0, ui.dp(4), 0, ui.dp(2))
                setOnClickListener {
                    notifExpanded = !notifExpanded
                    update()
                }
            }
            container.addView(toggle)
        }
        ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
    }
}
