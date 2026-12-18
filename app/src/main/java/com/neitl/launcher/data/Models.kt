package com.neitl.launcher.data

import android.app.PendingIntent

enum class BlockType(val id: String, val label: String, val shortLabel: String) {
    HEADER("header", "Часы, дата и батарея", "Часы и батарея"),
    SEARCH("search", "Поиск и калькулятор", "Поиск"),
    FAVORITES("favorites", "Избранные приложения", "Избранное"),
    SPEED_DIAL("speed_dial", "Быстрые контакты", "Быстрый звонок"),
    MEDIA("media", "Управление музыкой", "Музыка"),
    NOTIFICATIONS("notifications", "Лента уведомлений", "Уведомления"),
    NOTES("notes", "Заметки / список дел", "Заметки"),
    CALENDAR("calendar", "Календарь", "Календарь"),
    WIDGETS("widgets", "Виджеты Android", "Виджеты"),
    SYSTEM("system", "Статус системы", "Система");

    companion object {
        fun fromId(id: String): BlockType? = entries.firstOrNull { it.id == id }
        val DEFAULT_ORDER: List<BlockType> = entries.toList()
    }
}

data class AppItem(
    val packageName: String,
    val label: String,
    val labelLower: String = label.lowercase()
)

data class FolderItem(
    val id: String,
    val name: String,
    val packages: List<String>
)

data class WidgetEntry(
    val appWidgetId: Int,
    val heightDp: Int = 180
)

enum class LockType(val id: String, val label: String) {
    SWIPE("swipe", "Свайп"),
    PIN("pin", "PIN-код"),
    PATTERN("pattern", "Графический ключ"),
    PASSWORD("password", "Пароль");

    companion object {
        fun fromId(id: String?): LockType = entries.firstOrNull { it.id == id } ?: SWIPE
    }
}

data class NoteItem(
    val id: Long,
    val text: String,
    val done: Boolean = false
)

data class SpeedDialEntry(
    val id: Long,
    val name: String,
    val number: String
)

data class NotifItem(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val contentIntent: PendingIntent?,
    val isClearable: Boolean,
    val visibility: Int = 1
)

data class CalendarEventItem(
    val id: Long,
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean
)

data class WritableCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isPrimary: Boolean
)

data class MediaState(
    val active: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val packageName: String = ""
)

data class SystemSnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float,
    val ramUsedGb: Float,
    val ramTotalGb: Float,
    val storageFreeGb: Float,
    val storageTotalGb: Float,
    val networkLabel: String
)

data class ContactEntry(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val number: String,
    val normalizedNumber: String,
    val starred: Boolean = false
)

enum class CallDirection {
    INCOMING,
    OUTGOING,
    MISSED,
    OTHER
}

data class CallLogEntry(
    val id: Long,
    val number: String,
    val cachedName: String,
    val direction: CallDirection,
    val timestampMillis: Long,
    val durationSec: Long
)

data class WeatherDayForecast(
    val dateIso: String,
    val tempMinC: Int,
    val tempMaxC: Int,
    val weatherCode: Int
)

data class WeatherSnapshot(
    val city: String,
    val lat: Double,
    val lon: Double,
    val tempC: Int,
    val feelsLikeC: Int,
    val weatherCode: Int,
    val windKmh: Int,
    val fetchedAtMs: Long,
    val daily: List<WeatherDayForecast>
)
