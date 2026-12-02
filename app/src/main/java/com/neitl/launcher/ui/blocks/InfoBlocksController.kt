package com.neitl.launcher.ui.blocks

import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.provider.AlarmClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.neitl.launcher.R
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.MediaState
import com.neitl.launcher.provider.MediaProvider
import com.neitl.launcher.provider.SystemStatusProvider
import com.neitl.launcher.ui.DialerActivity
import com.neitl.launcher.ui.SettingsActivity
import com.neitl.launcher.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

class InfoBlocksController(
    private val ui: UiChrome,
    private val systemProvider: SystemStatusProvider,
    private val mediaProvider: MediaProvider,
    private val bgExecutor: ExecutorService,
    private val mainHandler: Handler,
    private val ruLocale: Locale,
    private val timeFmt: SimpleDateFormat,
    private val dateFmt: SimpleDateFormat,
    private val isTwoColumnProvider: () -> Boolean,
    private val onOpenDrawer: () -> Unit
) {
    // Header refs
    private var clockView: TextView? = null
    private var dateView: TextView? = null
    private var headerBatteryView: TextView? = null

    // Media refs
    private var mediaRoot: LinearLayout? = null
    private var mediaTitleView: TextView? = null
    private var mediaArtistView: TextView? = null
    private var mediaPlayPauseBtn: TextView? = null
    private var latestMediaState: MediaState = MediaState()

    // System telemetry refs (updated in place — no view recreation per tick)
    private var systemLine1: TextView? = null
    private var systemLine2: TextView? = null

    fun clearViews() {
        clockView = null
        dateView = null
        headerBatteryView = null
        mediaRoot = null
        mediaTitleView = null
        mediaArtistView = null
        mediaPlayPauseBtn = null
        systemLine1 = null
        systemLine2 = null
    }

    fun onMediaUpdated(state: MediaState) {
        latestMediaState = state
        updateMedia()
    }

    // -------------------------------------------------------------------------
    // BLOCK 1: HEADER
    // -------------------------------------------------------------------------
    fun buildHeader(): View {
        val ctx = ui.activity
        val landscape = isTwoColumnProvider()
        val widthDp = ctx.resources.configuration.screenWidthDp
        val narrow = widthDp <= 360
        val tablet = widthDp >= 720
        val chipSizeDp = when {
            narrow -> 44
            widthDp < 420 -> 42
            else -> 46
        }
        val chipGapDp = 6

        val root = LinearLayout(ctx).apply {
            orientation = if (narrow && !landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (narrow && !landscape) Gravity.START else Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(2), 0, ui.dp(10))
        }

        val left = LinearLayout(ctx).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (landscape) gravity = Gravity.BOTTOM
            layoutParams = if (narrow && !landscape) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            } else {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ui.dp(8)
                }
            }
            contentDescription = "Открыть часы"
            setOnClickListener { openClockApp() }
        }

        clockView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                tablet -> 44f
                landscape -> 34f
                narrow -> 36f
                else -> 38f
            }
            maxLines = 1
            setTextColor(ui.color(R.color.text_primary))
            includeFontPadding = false
        }

        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (landscape) {
                setPadding(ui.dp(16), 0, 0, ui.dp(4))
            } else {
                setPadding(0, ui.dp(3), 0, 0)
            }
        }

        val metaTextSize = when {
            tablet -> 14f
            narrow -> 12f
            else -> 12.5f
        }
        dateView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = metaTextSize
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_secondary))
        }

        headerBatteryView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = metaTextSize
            maxLines = 1
            setPadding(ui.dp(if (narrow) 8 else 10), 0, 0, 0)
            setTextColor(ui.color(R.color.text_secondary))
        }

        metaRow.addView(dateView)
        metaRow.addView(headerBatteryView)
        left.addView(clockView)
        left.addView(metaRow)

        val btnDialer = ui.makeIconChipButton(R.drawable.ic_phone, "Телефон и контакты", chipSizeDp) {
            val phoneIntent = ctx.packageManager.getLaunchIntentForPackage(AppUpdater.PHONE_PACKAGE)
            if (phoneIntent != null) {
                phoneIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                phoneIntent.putExtra(AppRepository.EXTRA_THEME, ui.theme.id.id)
                try {
                    ctx.startActivity(phoneIntent)
                } catch (_: Exception) {
                    ctx.startActivity(Intent(ctx, DialerActivity::class.java))
                }
            } else {
                ctx.startActivity(Intent(ctx, DialerActivity::class.java))
            }
        }

        val btnSms = ui.makeIconChipButton(R.drawable.ic_sms, "Сообщения", chipSizeDp) {
            val smsIntent = ctx.packageManager.getLaunchIntentForPackage(AppUpdater.SMS_PACKAGE)
            if (smsIntent != null) {
                smsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                smsIntent.putExtra(AppRepository.EXTRA_THEME, ui.theme.id.id)
                try {
                    ctx.startActivity(smsIntent)
                } catch (_: Exception) {
                    openFallbackMessaging(ctx)
                }
            } else {
                openFallbackMessaging(ctx)
            }
        }

        val btnDrawer = ui.makeIconChipButton(R.drawable.ic_menu, "Все приложения", chipSizeDp) {
            onOpenDrawer()
        }

        val btnSettings = ui.makeIconChipButton(R.drawable.ic_settings, "Настройки", chipSizeDp) {
            ctx.startActivity(Intent(ctx, SettingsActivity::class.java))
        }

        root.addView(left)

        if (narrow && !landscape) {
            // Sleek 4-button terminal action bar on narrow screens (e.g. 384px mini-phone)
            // so clock, date, and battery never wrap or collide
            val actionsRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = ui.dp(8)
                }
            }
            listOf(btnDialer, btnSms, btnDrawer, btnSettings).forEachIndexed { idx, btn ->
                btn.layoutParams = LinearLayout.LayoutParams(0, ui.dp(chipSizeDp), 1f).apply {
                    if (idx < 3) marginEnd = ui.dp(chipGapDp)
                }
                actionsRow.addView(btn)
            }
            root.addView(actionsRow)
        } else {
            listOf(btnDialer, btnSms, btnDrawer, btnSettings).forEachIndexed { idx, btn ->
                if (idx > 0) {
                    (btn.layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(chipGapDp)
                }
                root.addView(btn)
            }
        }
        return root
    }

    private fun openFallbackMessaging(ctx: android.content.Context) {
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_MESSAGING)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun updateClockAndBattery(batteryIntent: Intent? = null) {
        val now = Date()
        clockView?.text = timeFmt.format(now)
        dateView?.text = dateFmt.format(now).lowercase(ruLocale)
        if (headerBatteryView == null) return

        val intent = if (batteryIntent?.action == Intent.ACTION_BATTERY_CHANGED) {
            batteryIntent
        } else {
            ui.activity.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } ?: return

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        applyBattery(pct, charging)
    }

    private fun applyBattery(percent: Int, isCharging: Boolean) {
        headerBatteryView?.apply {
            text = if (isCharging) "⚡${percent}%" else "${percent}%"
            setTextColor(
                when {
                    isCharging -> ui.color(R.color.accent_green)
                    percent <= 15 -> ui.color(R.color.accent_red)
                    else -> ui.color(R.color.text_secondary)
                }
            )
        }
    }

    // -------------------------------------------------------------------------
    // BLOCK 4: MEDIA
    // -------------------------------------------------------------------------
    fun buildMedia(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }
        mediaRoot = root

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.chipBg()
            setPadding(ui.dp(11), ui.dp(9), ui.dp(8), ui.dp(9))
        }

        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { mediaProvider.openPlayer() }
            setOnLongClickListener {
                ui.onStartBlockDrag(root, BlockType.MEDIA)
                true
            }
        }

        mediaTitleView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_primary))
        }

        mediaArtistView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_secondary))
        }

        info.addView(mediaTitleView)
        info.addView(mediaArtistView)

        val btnPrev = ui.makeInlineAction("|<", "Предыдущий трек") { mediaProvider.previous() }
        mediaPlayPauseBtn = ui.makeInlineAction("||", "Пауза или воспроизведение") { mediaProvider.playPause() }
        val btnNext = ui.makeInlineAction(">|", "Следующий трек") { mediaProvider.next() }

        row.addView(info)
        row.addView(btnPrev)
        row.addView(mediaPlayPauseBtn)
        row.addView(btnNext)

        root.addView(row)
        root.addView(ui.makeDivider().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(10)
        })
        return root
    }

    fun updateMedia() {
        val root = mediaRoot ?: return
        val s = latestMediaState
        if (!s.active) {
            root.visibility = View.GONE
            return
        }
        root.visibility = View.VISIBLE
        mediaTitleView?.text = "♪ ${s.title}"
        mediaArtistView?.text = s.artist.ifEmpty { s.packageName.substringAfterLast('.') }
        mediaPlayPauseBtn?.text = if (s.isPlaying) "||" else "▶"
    }

    // -------------------------------------------------------------------------
    // BLOCK 9: SYSTEM TELEMETRY (off-main-thread read, in-place TextView update)
    // -------------------------------------------------------------------------
    fun buildSystem(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(6))
        }
        val (hdr, hdrTitle) = ui.makeSectionHeaderPair(ctx.getString(R.string.section_system), null, null)
        root.addView(hdr)

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        systemLine1 = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(ui.color(R.color.text_secondary))
            setPadding(0, ui.dp(2), 0, ui.dp(2))
        }
        systemLine2 = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(ui.color(R.color.text_secondary))
            setPadding(0, ui.dp(2), 0, ui.dp(2))
        }
        body.addView(systemLine1)
        body.addView(systemLine2)
        root.addView(body)

        ui.bindCollapsibleDraggableHeader(hdrTitle, root, body, BlockType.SYSTEM) {
            ctx.getString(R.string.section_system)
        }
        return root
    }

    fun updateSystem() {
        if (systemLine1 == null || bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val s = systemProvider.readSnapshot()
                val l1 = String.format(
                    Locale.US,
                    "RAM   %.1f / %.1f GB   NET  %s",
                    s.ramUsedGb, s.ramTotalGb, s.networkLabel
                )
                val l2 = String.format(
                    Locale.US,
                    "DISK  %.1f GB FREE    BAT  %d%% (%.1f°C)",
                    s.storageFreeGb, s.batteryPercent, s.batteryTempC
                )
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    systemLine1?.text = l1
                    systemLine2?.text = l2
                    applyBattery(s.batteryPercent, s.isCharging)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun openClockApp() {
        try {
            ui.activity.startActivity(
                Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
