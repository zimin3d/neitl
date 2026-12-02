package com.neitl.launcher.util

import com.neitl.launcher.data.ContactEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PhoneUtils {

    /**
     * Normalizes a phone number: preserves a single leading '+' and ASCII digits 0-9.
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length)
        trimmed.forEachIndexed { idx, ch ->
            when {
                ch == '+' && sb.isEmpty() -> sb.append('+')
                ch in '0'..'9' -> sb.append(ch)
                ch == '*' || ch == '#' -> if (idx >= 0) sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Returns only ASCII digits 0-9 from [raw].
     */
    fun digitsOnly(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * Formats phone numbers into a clean monospace-friendly representation.
     * Supports +7 / 8 Russian 11-digit numbers and leaves international/short numbers clean.
     */
    fun formatNumber(raw: String): String {
        val norm = normalize(raw)
        if (norm.isEmpty()) return raw.trim()
        if (norm.contains('*') || norm.contains('#')) return norm

        val digits = digitsOnly(norm)
        if (norm.startsWith("+7") && digits.length == 11) {
            return "+7 ${digits.substring(1, 4)} ${digits.substring(4, 7)}-${digits.substring(7, 9)}-${digits.substring(9, 11)}"
        }
        if (norm.startsWith("8") && digits.length == 11) {
            return "8 ${digits.substring(1, 4)} ${digits.substring(4, 7)}-${digits.substring(7, 9)}-${digits.substring(9, 11)}"
        }
        if (digits.length == 10 && !norm.startsWith("+")) {
            return "${digits.substring(0, 3)} ${digits.substring(3, 6)}-${digits.substring(6, 8)}-${digits.substring(8, 10)}"
        }
        return norm
    }

    /**
     * Converts Latin and Cyrillic letters (plus digits) into a T9 keypad digit string.
     */
    fun toT9Digits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase(Locale.ROOT)) {
            val d = when (ch) {
                in '0'..'9' -> ch
                'a', 'b', 'c', 'а', 'б', 'в', 'г' -> '2'
                'd', 'e', 'f', 'д', 'е', 'ё', 'ж', 'з' -> '3'
                'g', 'h', 'i', 'и', 'й', 'к', 'л' -> '4'
                'j', 'k', 'l', 'м', 'н', 'о', 'п' -> '5'
                'm', 'n', 'o', 'р', 'с', 'т', 'у' -> '6'
                'p', 'q', 'r', 's', 'ф', 'х', 'ц', 'ч' -> '7'
                't', 'u', 'v', 'ш', 'щ', 'ъ', 'ы' -> '8'
                'w', 'x', 'y', 'z', 'ь', 'э', 'ю', 'я' -> '9'
                else -> null
            }
            if (d != null) sb.append(d)
        }
        return sb.toString()
    }

    /**
     * Filters and ranks contacts by name, phone number, or T9 digit sequence.
     * Starred contacts and prefix matches rank higher.
     */
    fun filterContacts(
        contacts: List<ContactEntry>,
        query: String,
        limit: Int = 50
    ): List<ContactEntry> {
        if (limit <= 0) return emptyList()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return contacts.take(limit)

        val qLower = trimmed.lowercase(Locale.ROOT)
        val qDigits = digitsOnly(trimmed)
        val isT9Query = qDigits.isNotEmpty() && trimmed.all { it in '0'..'9' || it == '+' || it == ' ' || it == '-' }

        data class Scored(val entry: ContactEntry, val score: Int)

        val scored = ArrayList<Scored>()
        for (c in contacts) {
            val nameLower = c.name.lowercase(Locale.ROOT)
            val numDigits = digitsOnly(c.normalizedNumber)
            val t9Name = if (isT9Query) toT9Digits(c.name) else ""

            val baseScore = when {
                nameLower.startsWith(qLower) -> 100
                nameLower.contains(qLower) -> 70
                qDigits.isNotEmpty() && numDigits.contains(qDigits) ->
                    if (numDigits.startsWith(qDigits)) 90 else 65
                isT9Query && t9Name.startsWith(qDigits) -> 85
                isT9Query && c.name.split(' ', '-', '_').any { toT9Digits(it).startsWith(qDigits) } -> 75
                isT9Query && t9Name.contains(qDigits) -> 50
                else -> 0
            }
            if (baseScore > 0) {
                val starBonus = if (c.starred) 10 else 0
                scored.add(Scored(c, baseScore + starBonus))
            }
        }

        scored.sortWith(
            compareByDescending<Scored> { it.score }
                .thenBy { it.entry.name.lowercase(Locale.ROOT) }
        )
        return scored.take(limit).map { it.entry }
    }

    /**
     * Formats call duration in seconds into compact Russian monospace text (e.g. "0с", "45с", "2м 15с", "1ч 05м").
     */
    fun formatDuration(durationSec: Long): String {
        val sec = durationSec.coerceAtLeast(0L)
        if (sec < 60L) return "${sec}с"
        val mins = sec / 60L
        val remSec = sec % 60L
        if (mins < 60L) {
            return if (remSec == 0L) "${mins}м" else "${mins}м ${remSec}с"
        }
        val hours = mins / 60L
        val remMins = mins % 60L
        return String.format(Locale.US, "%dч %02dм", hours, remMins)
    }

    /**
     * Formats a call timestamp relative to [nowMillis].
     */
    fun formatRelativeTime(timestampMillis: Long, nowMillis: Long): String {
        val diff = nowMillis - timestampMillis
        if (diff < 0L) {
            return SimpleDateFormat("dd.MM HH:mm", Locale.US).format(Date(timestampMillis))
        }
        val mins = diff / 60_000L
        val hours = diff / 3_600_000L
        val days = diff / 86_400_000L
        return when {
            mins < 1L -> "только что"
            mins < 60L -> "${mins}м назад"
            hours < 24L -> "${hours}ч назад"
            days == 1L -> "вчера"
            days < 7L -> "${days}д назад"
            else -> SimpleDateFormat("dd.MM", Locale.US).format(Date(timestampMillis))
        }
    }
}
