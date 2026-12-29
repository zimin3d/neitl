package com.neitl.launcher.ui.blocks

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.provider.CalendarContract
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import com.neitl.launcher.R
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.CalendarEventItem
import com.neitl.launcher.data.WritableCalendar
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.ui.ThemeManager
import com.neitl.launcher.util.CalendarUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

class CalendarBlockController(
    private val ui: UiChrome,
    private val calendarProvider: CalendarProvider,
    private val bgExecutor: ExecutorService,
    private val mainHandler: Handler,
    private val timeFmt: SimpleDateFormat,
    private val readCalReqCode: Int,
    private val writeCalReqCode: Int
) {
    private var bodyContainer: LinearLayout? = null
    private var monthTitleView: TextView? = null
    private var gridContainer: LinearLayout? = null
    private var dayEventsContainer: LinearLayout? = null

    private var displayedYear: Int
    private var displayedMonth: Int
    private var selectedYear: Int
    private var selectedMonth: Int
    private var selectedDay: Int
    private var monthEventsByDay: Map<Int, List<CalendarEventItem>> = emptyMap()
    private var pendingAddEventAfterGrant = false

    init {
        val now = Calendar.getInstance()
        displayedYear = now.get(Calendar.YEAR)
        displayedMonth = now.get(Calendar.MONTH)
        selectedYear = displayedYear
        selectedMonth = displayedMonth
        selectedDay = now.get(Calendar.DAY_OF_MONTH)
    }

    fun clearViews() {
        bodyContainer = null
        monthTitleView = null
        gridContainer = null
        dayEventsContainer = null
    }

    fun onWritePermissionResult(granted: Boolean) {
        if (pendingAddEventAfterGrant) {
            pendingAddEventAfterGrant = false
            openAddEventDialog(allowDirectWrite = granted)
        }
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val (hdr, hdrTitle) = ui.makeSectionHeaderPair(ctx.getString(R.string.section_calendar), "→") {
            val intent = Intent(
                Intent.ACTION_VIEW,
                CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
            )
            val resolvedPkg = ctx.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
            if (resolvedPkg != null && ui.prefs.isPackageBlocked(resolvedPkg)) {
                Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                return@makeSectionHeaderPair
            }
            try {
                ctx.startActivity(intent)
            } catch (_: Exception) {
            }
        }
        root.addView(hdr)

        bodyContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Month navigation bar: [‹] МЕСЯЦ ГГГГ [›] [•] [+]
        val navRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(2), 0, ui.dp(6))
        }
        val btnPrev = makeNavBtn("‹", "Предыдущий месяц") { shiftMonth(-1) }
        monthTitleView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (ctx.resources.configuration.screenWidthDp <= 340) 11f else 11.5f
            letterSpacing = 0.05f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTextColor(ui.color(R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnNext = makeNavBtn("›", "Следующий месяц") { shiftMonth(1) }
        val btnToday = makeNavBtn("•", "Сегодня") { jumpToToday() }
        val btnAdd = makeNavBtn("+", "Новое событие") { requestAddEvent() }.apply {
            setTextColor(ui.color(R.color.accent_green))
        }

        navRow.addView(btnPrev)
        navRow.addView(monthTitleView)
        navRow.addView(btnNext)
        navRow.addView(btnToday)
        navRow.addView(btnAdd)

        gridContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        dayEventsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(6), 0, 0)
        }

        bodyContainer!!.addView(navRow)
        bodyContainer!!.addView(gridContainer)
        bodyContainer!!.addView(dayEventsContainer)

        root.addView(bodyContainer)
        ui.bindCollapsibleDraggableHeader(hdrTitle, root, bodyContainer!!, BlockType.CALENDAR) {
            ctx.getString(R.string.section_calendar)
        }
        return root
    }

    fun update(forceRefresh: Boolean = false) {
        if (gridContainer == null) return
        monthTitleView?.text = CalendarUtils.monthTitleRu(displayedYear, displayedMonth)

        if (!calendarProvider.hasReadPermission()) {
            monthEventsByDay = emptyMap()
            renderMonthGrid()
            renderPermissionPrompt()
            return
        }

        renderMonthGrid()
        if (bgExecutor.isShutdown) return
        val y = displayedYear
        val m = displayedMonth
        try {
            bgExecutor.execute {
                val events = calendarProvider.getMonthEvents(y, m, forceRefresh = forceRefresh)
                val bucketed = CalendarUtils.bucketEventsByDay(events, y, m)
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    if (y != displayedYear || m != displayedMonth) return@post
                    monthEventsByDay = bucketed
                    renderMonthGrid()
                    renderSelectedDayEvents()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun shiftMonth(delta: Int) {
        val cal = Calendar.getInstance().apply {
            clear()
            set(displayedYear, displayedMonth, 1)
            add(Calendar.MONTH, delta)
        }
        displayedYear = cal.get(Calendar.YEAR)
        displayedMonth = cal.get(Calendar.MONTH)
        selectedYear = displayedYear
        selectedMonth = displayedMonth
        selectedDay = 1
        update()
    }

    private fun jumpToToday() {
        val now = Calendar.getInstance()
        displayedYear = now.get(Calendar.YEAR)
        displayedMonth = now.get(Calendar.MONTH)
        selectedYear = displayedYear
        selectedMonth = displayedMonth
        selectedDay = now.get(Calendar.DAY_OF_MONTH)
        update()
    }

    private fun renderMonthGrid() {
        val container = gridContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()

        val narrow = ctx.resources.configuration.screenWidthDp <= 340
        val now = Calendar.getInstance()
        val todayY = now.get(Calendar.YEAR)
        val todayM = now.get(Calendar.MONTH)
        val todayD = now.get(Calendar.DAY_OF_MONTH)
        val cellGap = ui.dp(1)

        // Weekday header row (aligned pixel-for-pixel with day cells below)
        val weekHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, ui.dp(4))
        }
        CalendarUtils.RU_WEEKDAYS.forEachIndexed { idx, wd ->
            val tv = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = if (narrow) 10f else 10.5f
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                text = wd
                setTextColor(ui.color(if (idx >= 5) R.color.text_muted else R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = cellGap
                    marginEnd = cellGap
                }
            }
            weekHeader.addView(tv)
        }
        container.addView(weekHeader)

        val cells = CalendarUtils.buildMonthGrid(displayedYear, displayedMonth)
        val cellHeight = ui.dp(if (narrow) 36 else 40)
        val density = ctx.resources.displayMetrics.density
        val dotSize = ui.dp(4)

        cells.chunked(7).forEach { week ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            week.forEach { cell ->
                val isToday = cell.year == todayY && cell.monthZeroBased == todayM && cell.dayOfMonth == todayD
                val isSelected = cell.year == selectedYear && cell.monthZeroBased == selectedMonth && cell.dayOfMonth == selectedDay
                val hasEvents = cell.inCurrentMonth && !monthEventsByDay[cell.dayOfMonth].isNullOrEmpty()

                val cellBox = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, cellHeight, 1f).apply {
                        setMargins(cellGap, cellGap, cellGap, cellGap)
                    }
                    background = when {
                        isSelected -> GradientDrawable().apply {
                            setColor(ui.theme.chip)
                            setStroke((1 * density).toInt().coerceAtLeast(1), ui.theme.accent)
                            cornerRadius = 4 * density
                        }
                        isToday -> GradientDrawable().apply {
                            setColor(ui.theme.surface)
                            setStroke((1 * density).toInt().coerceAtLeast(1), ui.theme.border)
                            cornerRadius = 4 * density
                        }
                        else -> ui.rowBg()
                    }
                    setOnClickListener {
                        selectedYear = cell.year
                        selectedMonth = cell.monthZeroBased
                        selectedDay = cell.dayOfMonth
                        if (!cell.inCurrentMonth) {
                            displayedYear = cell.year
                            displayedMonth = cell.monthZeroBased
                            update()
                        } else {
                            renderMonthGrid()
                            renderSelectedDayEvents()
                        }
                    }
                }

                // Dead-center day number inside frame (never shifted by event dot)
                val dayTv = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = if (narrow) 11.5f else 12f
                    text = cell.dayOfMonth.toString()
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    includeFontPadding = false
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    setTextColor(
                        when {
                            isToday -> ui.theme.accent
                            !cell.inCurrentMonth -> ui.theme.border
                            isSelected -> ui.theme.textPrimary
                            else -> ui.theme.textSecondary
                        }
                    )
                }
                cellBox.addView(dayTv)

                if (hasEvents) {
                    val dot = View(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(if (isToday || isSelected) ui.theme.accent else ui.theme.textSecondary)
                        }
                        layoutParams = FrameLayout.LayoutParams(
                            dotSize,
                            dotSize,
                            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                        ).apply {
                            bottomMargin = ui.dp(3)
                        }
                    }
                    cellBox.addView(dot)
                }

                row.addView(cellBox)
            }
            container.addView(row)
        }
        ThemeManager.applyTypography(container, ui.prefs.getFontScale(), ui.prefs.isBoldText())
    }

    private fun renderPermissionPrompt() {
        val container = dayEventsContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()
        val prompt = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = ctx.getString(R.string.grant_calendar)
            setTextColor(ui.color(R.color.accent_amber))
            minHeight = ui.dp(44)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    ctx,
                    arrayOf(Manifest.permission.READ_CALENDAR),
                    readCalReqCode
                )
            }
        }
        container.addView(prompt)
        ThemeManager.applyTypography(container, ui.prefs.getFontScale(), ui.prefs.isBoldText())
    }

    private fun renderSelectedDayEvents() {
        val container = dayEventsContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()

        val dayEvents = if (selectedYear == displayedYear && selectedMonth == displayedMonth) {
            monthEventsByDay[selectedDay].orEmpty()
        } else {
            emptyList()
        }

        if (dayEvents.isEmpty()) {
            container.addView(ui.makeMutedLine("событий на %02d.%02d нет".format(selectedDay, selectedMonth + 1)))
        } else {
            dayEvents.take(5).forEach { ev ->
                val whenText = if (ev.allDay) "весь день" else timeFmt.format(Date(ev.beginMillis))
                val line = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    text = "$whenText · ${ev.title}"
                    setTextColor(ui.color(R.color.text_primary))
                    setPadding(0, ui.dp(3), 0, ui.dp(3))
                }
                container.addView(line)
            }
        }

        val addBtn = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = String.format(Locale.US, "[+ СОБЫТИЕ НА %02d.%02d]", selectedDay, selectedMonth + 1)
            gravity = Gravity.CENTER
            minHeight = ui.dp(44)
            background = ui.chipBg()
            setTextColor(ui.color(R.color.accent_green))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = ui.dp(6)
            }
            ui.attachPressScale(this)
            setOnClickListener { requestAddEvent() }
        }
        container.addView(addBtn)
        ThemeManager.applyTypography(container, ui.prefs.getFontScale(), ui.prefs.isBoldText())
    }

    private fun requestAddEvent() {
        if (calendarProvider.hasWritePermission()) {
            openAddEventDialog(allowDirectWrite = true)
        } else {
            pendingAddEventAfterGrant = true
            ActivityCompat.requestPermissions(
                ui.activity,
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                writeCalReqCode
            )
        }
    }

    private fun openAddEventDialog(allowDirectWrite: Boolean) {
        if (!allowDirectWrite || bgExecutor.isShutdown) {
            showAddEventForm(emptyList())
            return
        }
        try {
            bgExecutor.execute {
                val cals = calendarProvider.getWritableCalendars()
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    showAddEventForm(cals)
                }
            }
        } catch (_: Exception) {
            showAddEventForm(emptyList())
        }
    }

    private fun showAddEventForm(calendars: List<WritableCalendar>) {
        val ctx = ui.activity
        val scroll = ScrollView(ctx)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(6))
        }
        scroll.addView(box)

        val titleInput = EditText(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            hint = "Название события"
            setSingleLine(true)
        }
        val timeInput = EditText(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            hint = "Начало (ЧЧ:ММ), напр. 10:00"
            setText("10:00")
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        }
        val noteInput = EditText(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            hint = "Заметка (необязательно)"
            maxLines = 2
        }

        // Duration / all-day selector chips
        val durations = listOf("30м" to 30, "1ч" to 60, "2ч" to 120, "весь день" to 0)
        var selectedDurIdx = 1 // 1ч default
        val durRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ui.dp(6), 0, ui.dp(6))
        }
        val durBtns = mutableListOf<TextView>()
        val refreshDur = {
            durBtns.forEachIndexed { idx, tv ->
                val sel = idx == selectedDurIdx
                tv.setTextColor(if (sel) ui.theme.accent else ui.theme.textSecondary)
                tv.text = if (sel) "[${durations[idx].first}]" else durations[idx].first
            }
            timeInput.isEnabled = durations[selectedDurIdx].second > 0
            timeInput.alpha = if (timeInput.isEnabled) 1f else 0.4f
        }
        durations.forEachIndexed { idx, (label, _) ->
            val tv = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = label
                gravity = Gravity.CENTER
                minHeight = ui.dp(38)
                background = ui.chipBg()
                layoutParams = LinearLayout.LayoutParams(0, ui.dp(38), 1f).apply {
                    if (idx < durations.lastIndex) marginEnd = ui.dp(4)
                }
                setOnClickListener {
                    selectedDurIdx = idx
                    refreshDur()
                }
            }
            durBtns.add(tv)
            durRow.addView(tv)
        }
        refreshDur()

        var chosenCalIdx = 0
        val calBtn = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            minHeight = ui.dp(38)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
            background = ui.chipBg()
            setTextColor(ui.theme.textSecondary)
            if (calendars.isNotEmpty()) {
                text = "Календарь: ${calendars[0].displayName}"
                if (calendars.size > 1) {
                    setOnClickListener {
                        chosenCalIdx = (chosenCalIdx + 1) % calendars.size
                        text = "Календарь: ${calendars[chosenCalIdx].displayName}"
                    }
                }
            } else {
                text = "Откроется системный календарь"
            }
        }

        box.addView(titleInput)
        box.addView(timeInput)
        box.addView(durRow)
        box.addView(noteInput)
        box.addView(calBtn)

        val dateLabel = String.format(Locale.US, "%02d.%02d.%04d", selectedDay, selectedMonth + 1, selectedYear)
        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("Событие · $dateLabel")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val title = titleInput.text?.toString()?.trim().orEmpty()
                if (title.isEmpty()) {
                    Toast.makeText(ctx, "Введите название события", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val durMin = durations[selectedDurIdx].second
                val allDay = durMin == 0
                val hm = if (allDay) 0 to 0 else (CalendarUtils.parseTimeHm(timeInput.text?.toString().orEmpty()) ?: (10 to 0))
                val startCal = Calendar.getInstance().apply {
                    clear()
                    set(selectedYear, selectedMonth, selectedDay, hm.first, hm.second, 0)
                }
                val beginMs = startCal.timeInMillis
                val endMs = if (allDay) beginMs + 24L * 60L * 60L * 1000L else beginMs + durMin * 60L * 1000L
                val desc = noteInput.text?.toString()?.trim().orEmpty()

                val targetCal = calendars.getOrNull(chosenCalIdx)
                if (targetCal != null && calendarProvider.hasWritePermission() && !bgExecutor.isShutdown) {
                    bgExecutor.execute {
                        val ok = calendarProvider.insertEvent(targetCal.id, title, beginMs, endMs, allDay, desc)
                        mainHandler.post {
                            if (ctx.isFinishing || ctx.isDestroyed) return@post
                            if (ok) {
                                Toast.makeText(ctx, "Событие добавлено", Toast.LENGTH_SHORT).show()
                                update(forceRefresh = true)
                            } else {
                                launchSystemInsertEvent(title, beginMs, endMs, allDay, desc)
                            }
                        }
                    }
                } else {
                    launchSystemInsertEvent(title, beginMs, endMs, allDay, desc)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun launchSystemInsertEvent(
        title: String,
        beginMs: Long,
        endMs: Long,
        allDay: Boolean,
        desc: String
    ) {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            if (desc.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, desc)
        }
        try {
            ui.activity.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(ui.activity, "Не найден системный календарь", Toast.LENGTH_SHORT).show()
        }
    }

    private fun makeNavBtn(label: String, desc: String, onClick: () -> Unit): TextView {
        val narrow = ui.activity.resources.configuration.screenWidthDp <= 340
        return TextView(ui.activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (narrow) 13f else 14f
            text = "[$label]"
            contentDescription = desc
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            minWidth = ui.dp(if (narrow) 34 else 40)
            minHeight = ui.dp(40)
            background = ui.rowBg()
            setTextColor(ui.color(R.color.text_secondary))
            setOnClickListener { onClick() }
        }
    }
}
