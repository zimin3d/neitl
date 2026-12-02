package com.neitl.launcher.util

import com.neitl.launcher.data.CalendarEventItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CalendarUtilsTest {

    @Test
    fun buildsMondayFirstMonthGrid() {
        // December 2026 starts on Tuesday (1 leading day: Mon Nov 30), 31 days -> 35 cells
        val dec2026 = CalendarUtils.buildMonthGrid(2026, Calendar.DECEMBER)
        assertEquals(35, dec2026.size)
        assertEquals(30, dec2026[0].dayOfMonth)
        assertFalse(dec2026[0].inCurrentMonth)
        assertEquals(1, dec2026[1].dayOfMonth)
        assertTrue(dec2026[1].inCurrentMonth)
        assertEquals(31, dec2026[31].dayOfMonth)
        assertTrue(dec2026[31].inCurrentMonth)
        assertEquals(1, dec2026[32].dayOfMonth)
        assertFalse(dec2026[32].inCurrentMonth)

        // August 2026 starts on Saturday (5 leading days) + 31 days = 36 -> 42 cells
        val aug2026 = CalendarUtils.buildMonthGrid(2026, Calendar.AUGUST)
        assertEquals(42, aug2026.size)
        assertEquals(1, aug2026[5].dayOfMonth)
        assertTrue(aug2026[5].inCurrentMonth)

        assertEquals("ДЕКАБРЬ 2026", CalendarUtils.monthTitleRu(2026, Calendar.DECEMBER))
    }

    @Test
    fun bucketsSingleAndMultiDayEventsByDay() {
        val tz = TimeZone.getTimeZone("UTC")
        fun utcMs(year: Int, month: Int, day: Int, hour: Int): Long =
            Calendar.getInstance(tz).apply {
                clear()
                set(year, month, day, hour, 0, 0)
            }.timeInMillis

        val ev1 = CalendarEventItem(
            id = 1L,
            title = "Standup",
            beginMillis = utcMs(2026, Calendar.DECEMBER, 5, 10),
            endMillis = utcMs(2026, Calendar.DECEMBER, 5, 11),
            allDay = false
        )
        val evMulti = CalendarEventItem(
            id = 2L,
            title = "Trip",
            beginMillis = utcMs(2026, Calendar.DECEMBER, 10, 0),
            endMillis = utcMs(2026, Calendar.DECEMBER, 13, 0),
            allDay = true
        )
        val evOutside = CalendarEventItem(
            id = 3L,
            title = "Next year",
            beginMillis = utcMs(2027, Calendar.JANUARY, 2, 9),
            endMillis = utcMs(2027, Calendar.JANUARY, 2, 10),
            allDay = false
        )

        val buckets = CalendarUtils.bucketEventsByDay(
            listOf(ev1, evMulti, evOutside),
            2026,
            Calendar.DECEMBER,
            tz
        )
        assertEquals(listOf(1L), buckets[5]?.map { it.id })
        assertEquals(listOf(2L), buckets[10]?.map { it.id })
        assertEquals(listOf(2L), buckets[11]?.map { it.id })
        assertEquals(listOf(2L), buckets[12]?.map { it.id })
        assertNull(buckets[13])
    }

    @Test
    fun parsesTimeHmStrings() {
        assertEquals(9 to 30, CalendarUtils.parseTimeHm("9:30"))
        assertEquals(0 to 0, CalendarUtils.parseTimeHm("00:00"))
        assertEquals(23 to 59, CalendarUtils.parseTimeHm(" 23:59 "))
        assertNull(CalendarUtils.parseTimeHm("24:00"))
        assertNull(CalendarUtils.parseTimeHm("12:60"))
        assertNull(CalendarUtils.parseTimeHm("abc"))
        assertNull(CalendarUtils.parseTimeHm("10"))
    }
}
