package com.neitl.launcher.provider

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.neitl.launcher.data.CalendarEventItem

class CalendarProvider(private val context: Context) {

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun getUpcomingEvents(daysAhead: Int = 7, limit: Int = 5): List<CalendarEventItem> {
        if (!hasPermission()) return emptyList()

        val now = System.currentTimeMillis()
        val end = now + daysAhead * 24L * 60L * 60L * 1000L

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, now)
        ContentUris.appendId(uriBuilder, end)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY
        )

        val events = mutableListOf<CalendarEventItem>()
        try {
            context.contentResolver.query(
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
                    if (title.isNotEmpty() && endTime >= now) {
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
