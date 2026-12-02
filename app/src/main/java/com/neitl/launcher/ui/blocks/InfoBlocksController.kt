package com.neitl.launcher.ui.blocks

import android.Manifest
import android.content.Intent
import android.graphics.Typeface
import android.os.Handler
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import com.neitl.launcher.R
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.CalendarEventItem
import com.neitl.launcher.data.MediaState
import com.neitl.launcher.data.SystemSnapshot
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.provider.MediaProvider
import com.neitl.launcher.provider.SystemStatusProvider
import com.neitl.launcher.ui.DialerActivity
import com.neitl.launcher.ui.SettingsActivity
import com.neitl.launcher.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

class InfoBlocksController(
    private val ui: UiChrome,
    private val calendarProvider: CalendarProvider,
    private val systemProvider: SystemStatusProvider,
    private val mediaProvider: MediaProvider,
    private val bgExecutor: ExecutorService,
    private val mainHandler: Handler,
    private val ruLocale: Locale,
    private val timeFmt: SimpleDateFormat,
    private val dateFmt: SimpleDateFormat,
    private val eventDayFmt: SimpleDateFormat,
    private val isTwoColumnProvider: () -> Boolean,
    private val onOpenDrawer: () -> Unit,
    private val calendarReqCode: Int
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

    // Calendar refs
    private var calendarContainer: LinearLayout? = null

    // System telemetry refs (updated in place — no view recreation per 5s tick)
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
        calendarContainer = null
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
        val narrow = ctx.resources.configuration.screenWidthDp <= 340
        val chipSizeDp = if (narrow) 42 else 48
        val chipGapDp = if (narrow) 6 else 8

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(2), 0, ui.dp(10))
        }

        val left = LinearLayout(ctx).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (landscape) gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = ui.dp(if (narrow) 6 else 8)
            }
            contentDescription = "Открыть часы"
            setOnClickListener { openClockApp() }
        }

        clockView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                landscape -> 34f
                narrow -> 34f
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

        dateView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (narrow) 11.5f else 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_secondary))
        }

        headerBatteryView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (narrow) 11.5f else 12.5f
            maxLines = 1
            setPadding(ui.dp(if (narrow) 6 else 10), 0, 0, 0)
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
                try {
                    ctx.startActivity(phoneIntent)
                } catch (_: Exception) {
                    ctx.startActivity(Intent(ctx, DialerActivity::class.java))
                }
            } else {
                ctx.startActivity(Intent(ctx, DialerActivity::class.java))
            }
        }
        val btnDrawer = ui.makeIconChipButton(R.drawable.ic_menu, "Все приложения", chipSizeDp) {
            onOpenDrawer()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(chipGapDp)
        }
        val btnSettings = ui.makeIconChipButton(R.drawable.ic_settings, "Настройки", chipSizeDp) {
            ctx.startActivity(Intent(ctx, SettingsActivity::class.java))
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(chipGapDp)
        }

        root.addView(left)
        root.addView(btnDialer)
        root.addView(btnDrawer)
        root.addView(btnSettings)
        return root
    }

    fun updateClockAndBattery() {
        val now = Date()
        clockView?.text = timeFmt.format(now)
        dateView?.text = dateFmt.format(now).lowercase(ruLocale)
        if (headerBatteryView == null || bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val snap = systemProvider.readSnapshot()
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    applyBattery(snap)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyBattery(snap: SystemSnapshot) {
        headerBatteryView?.apply {
            text = if (snap.isCharging) "⚡${snap.batteryPercent}%" else "${snap.batteryPercent}%"
            setTextColor(
                when {
                    snap.isCharging -> ui.color(R.color.accent_green)
                    snap.batteryPercent <= 15 -> ui.color(R.color.accent_red)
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
    // BLOCK 7: CALENDAR (off-main-thread query)
    // -------------------------------------------------------------------------
    fun buildCalendar(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val (hdr, hdrTitle) = ui.makeSectionHeaderPair(ctx.getString(R.string.section_calendar), "→") {
            try {
                val intent = Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build())
                ctx.startActivity(intent)
            } catch (_: Exception) {
            }
        }
        root.addView(hdr)

        calendarContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(calendarContainer)
        ui.bindCollapsibleDraggableHeader(hdrTitle, root, calendarContainer!!, BlockType.CALENDAR) {
            ctx.getString(R.string.section_calendar)
        }
        return root
    }

    fun updateCalendar() {
        val container = calendarContainer ?: return
        val ctx = ui.activity

        if (!calendarProvider.hasPermission()) {
            container.removeAllViews()
            val prompt = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12.5f
                text = ctx.getString(R.string.grant_calendar)
                setTextColor(ui.color(R.color.accent_amber))
                setPadding(0, ui.dp(4), 0, ui.dp(4))
                setOnClickListener {
                    ActivityCompat.requestPermissions(
                        ctx,
                        arrayOf(Manifest.permission.READ_CALENDAR),
                        calendarReqCode
                    )
                }
            }
            container.addView(prompt)
            return
        }

        if (bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val events = calendarProvider.getUpcomingEvents(daysAhead = 7, limit = 5)
                mainHandler.post {
                    if (ctx.isFinishing || ctx.isDestroyed) return@post
                    renderCalendarEvents(events)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun renderCalendarEvents(events: List<CalendarEventItem>) {
        val container = calendarContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()

        if (events.isEmpty()) {
            container.addView(ui.makeMutedLine(ctx.getString(R.string.no_events)))
            return
        }

        val todayCal = Calendar.getInstance()
        val tomorrowCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }

        events.forEach { ev ->
            val evCal = Calendar.getInstance().apply { timeInMillis = ev.beginMillis }
            val dayLabel = when {
                isSameDay(evCal, todayCal) -> "сег"
                isSameDay(evCal, tomorrowCal) -> "звт"
                else -> eventDayFmt.format(Date(ev.beginMillis)).lowercase(ruLocale)
            }
            val whenText = if (ev.allDay) dayLabel else "$dayLabel ${timeFmt.format(Date(ev.beginMillis))}"

            val line = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = "$whenText · ${ev.title}"
                setTextColor(ui.color(R.color.text_primary))
                setPadding(0, ui.dp(4), 0, ui.dp(4))
            }
            container.addView(line)
        }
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
        if ((systemLine1 == null && headerBatteryView == null) || bgExecutor.isShutdown) return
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
                    applyBattery(s)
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

    private fun isSameDay(a: Calendar, b: Calendar): Boolean {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }
}
