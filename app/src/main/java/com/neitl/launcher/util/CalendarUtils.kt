package com.neitl.launcher.util

import com.neitl.launcher.data.CalendarEventItem
import java.util.Calendar
import java.util.TimeZone

data class CalendarDayCell(
    val year: Int,
    val monthZeroBased: Int,
    val dayOfMonth: Int,
    val inCurrentMonth: Boolean
)

object CalendarUtils {

    private val RU_MONTHS = arrayOf(
        "ЯНВАРЬ", "ФЕВРАЛЬ", "МАРТ", "АПРЕЛЬ", "МАЙ", "ИЮНЬ",
        "ИЮЛЬ", "АВГУСТ", "СЕНТЯБРЬ", "ОКТЯБРЬ", "НОЯБРЬ", "ДЕКАБРЬ"
    )

    val RU_WEEKDAYS = arrayOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС")

    fun monthTitleRu(year: Int, monthZeroBased: Int): String {
        val idx = monthZeroBased.coerceIn(0, 11)
        return "${RU_MONTHS[idx]} $year"
    }

    /**
     * Builds a Monday-first 7-column calendar grid (35 or 42 cells) for [year]/[monthZeroBased].
     */
    fun buildMonthGrid(year: Int, monthZeroBased: Int): List<CalendarDayCell> {
        val first = Calendar.getInstance().apply {
            clear()
            set(year, monthZeroBased, 1, 0, 0, 0)
        }
        val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
        // Calendar.DAY_OF_WEEK: SUNDAY=1, MONDAY=2, ..., SATURDAY=7 -> Monday-first offset 0..6
        val dow = first.get(Calendar.DAY_OF_WEEK)
        val leadingDays = (dow + 5) % 7

        val totalCells = if (leadingDays + daysInMonth <= 35) 35 else 42
        val cells = ArrayList<CalendarDayCell>(totalCells)

        val cursor = (first.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, -leadingDays)
        }
        for (i in 0 until totalCells) {
            val cy = cursor.get(Calendar.YEAR)
            val cm = cursor.get(Calendar.MONTH)
            val cd = cursor.get(Calendar.DAY_OF_MONTH)
            cells.add(
                CalendarDayCell(
                    year = cy,
                    monthZeroBased = cm,
                    dayOfMonth = cd,
                    inCurrentMonth = (cy == year && cm == monthZeroBased)
                )
            )
            cursor.add(Calendar.DAY_OF_MONTH, 1)
        }
        return cells
    }

    /**
     * Buckets [events] into day-of-month keys (1..31) for the target [year]/[monthZeroBased].
     */
    fun bucketEventsByDay(
        events: List<CalendarEventItem>,
        year: Int,
        monthZeroBased: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Map<Int, List<CalendarEventItem>> {
        if (events.isEmpty()) return emptyMap()
        val monthStart = Calendar.getInstance(timeZone).apply {
            clear()
            set(year, monthZeroBased, 1, 0, 0, 0)
        }
        val daysInMonth = monthStart.getActualMaximum(Calendar.DAY_OF_MONTH)
        val monthStartMs = monthStart.timeInMillis
        val monthEndMs = (monthStart.clone() as Calendar).apply {
            add(Calendar.MONTH, 1)
        }.timeInMillis

        val map = LinkedHashMap<Int, MutableList<CalendarEventItem>>()
        val cal = Calendar.getInstance(timeZone)

        for (ev in events) {
            val startMs = ev.beginMillis
            val endMs = if (ev.endMillis > startMs) ev.endMillis else startMs + 1L
            if (endMs <= monthStartMs || startMs >= monthEndMs) continue

            val clampedStart = maxOf(startMs, monthStartMs)
            val clampedEndInclusive = minOf(endMs - 1L, monthEndMs - 1L)

            cal.timeInMillis = clampedStart
            val firstDay = cal.get(Calendar.DAY_OF_MONTH).coerceIn(1, daysInMonth)
            cal.timeInMillis = clampedEndInclusive
            val lastDay = cal.get(Calendar.DAY_OF_MONTH).coerceIn(firstDay, daysInMonth)

            for (d in firstDay..lastDay) {
                map.getOrPut(d) { mutableListOf() }.add(ev)
            }
        }
        return map
    }

    /**
     * Parses "HH:MM" or "H:MM" into (hour, minute), or returns null if invalid.
     */
    fun parseTimeHm(raw: String): Pair<Int, Int>? {
        val parts = raw.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }
}
