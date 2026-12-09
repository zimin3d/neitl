package com.neitl.launcher.provider

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.neitl.launcher.data.CalendarEventItem
import com.neitl.launcher.data.WritableCalendar
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class CalendarProvider(context: Context) {

    private val appContext = context.applicationContext
    private val monthCache = ConcurrentHashMap<Pair<Int, Int>, List<CalendarEventItem>>()

    private fun isProviderAvailable(): Boolean {
        return try {
            appContext.packageManager.resolveContentProvider(CalendarContract.AUTHORITY, 0) != null
        } catch (_: Exception) {
            false
        }
    }

    fun hasPermission(): Boolean = hasReadPermission()

    fun hasReadPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasWritePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.WRITE_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun invalidateCache() {
        monthCache.clear()
    }

    fun getUpcomingEvents(daysAhead: Int = 7, limit: Int = 5): List<CalendarEventItem> {
        if (!hasReadPermission() || !isProviderAvailable()) return emptyList()
        val now = System.currentTimeMillis()
        val end = now + daysAhead * 24L * 60L * 60L * 1000L
        return queryInstances(now, end, limit).filter { it.endMillis >= now }
    }

    fun getMonthEvents(
        year: Int,
        monthZeroBased: Int,
        forceRefresh: Boolean = false
    ): List<CalendarEventItem> {
        if (!hasReadPermission() || !isProviderAvailable()) return emptyList()
        val key = year to monthZeroBased
        if (!forceRefresh) {
            monthCache[key]?.let { return it }
        }
        val startCal = Calendar.getInstance().apply {
            clear()
            set(year, monthZeroBased, 1, 0, 0, 0)
        }
        val endCal = (startCal.clone() as Calendar).apply {
            add(Calendar.MONTH, 1)
        }
        val events = queryInstances(startCal.timeInMillis, endCal.timeInMillis, limit = 300)
        monthCache[key] = events
        return events
    }

    fun getWritableCalendars(): List<WritableCalendar> {
        if (!hasReadPermission() || !isProviderAvailable()) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        val result = mutableListOf<WritableCalendar>()
        try {
            appContext.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val displayName = cursor.getString(1)?.trim().orEmpty()
                    val accountName = cursor.getString(2)?.trim().orEmpty()
                    val accountType = cursor.getString(3)?.trim().orEmpty()
                    val isPrimary = cursor.getInt(4) != 0
                    result.add(
                        WritableCalendar(
                            id = id,
                            displayName = displayName.ifEmpty { accountName.ifEmpty { "Календарь #$id" } },
                            accountName = accountName,
                            accountType = accountType,
                            isPrimary = isPrimary
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        // Default to Google Calendar primary first, then other Google calendars, then primary, then rest
        result.sortWith(
            compareByDescending<WritableCalendar> { it.accountType == "com.google" }
                .thenByDescending { it.isPrimary }
                .thenBy { it.displayName.lowercase() }
        )
        return result
    }

    fun insertEvent(
        calendarId: Long,
        title: String,
        beginMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        description: String = ""
    ): Boolean {
        if (!hasWritePermission()) return false
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title.trim())
            put(CalendarContract.Events.DTSTART, beginMillis)
            put(CalendarContract.Events.DTEND, endMillis.coerceAtLeast(beginMillis + 60_000L))
            put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            if (description.isNotBlank()) {
                put(CalendarContract.Events.DESCRIPTION, description.trim())
            }
        }
        return try {
            val uri = appContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            if (uri != null) {
                invalidateCache()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun queryInstances(startMillis: Long, endMillis: Long, limit: Int): List<CalendarEventItem> {
        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, startMillis)
        ContentUris.appendId(uriBuilder, endMillis)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY
        )

        val events = mutableListOf<CalendarEventItem>()
        try {
            appContext.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && events.size < limit) {
                    val id = cursor.getLong(0)
                    val title = cursor.getString(1)?.trim().orEmpty()
                    val begin = cursor.getLong(2)
                    val endTime = cursor.getLong(3)
                    val allDay = cursor.getInt(4) != 0
                    if (title.isNotEmpty()) {
                        events.add(
                            CalendarEventItem(
                                id = id,
                                title = title,
                                beginMillis = begin,
                                endMillis = endTime,
                                allDay = allDay
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
        return events
    }
}
