package com.neitl.launcher.util

import com.neitl.launcher.data.ContactEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUtilsTest {

    @Test
    fun normalizesAndFormatsPhoneNumbers() {
        assertEquals("+79991234567", PhoneUtils.normalize(" +7 (999) 123-45-67 "))
        assertEquals("89991234567", PhoneUtils.normalize("8-999-123-45-67"))
        assertEquals("*100#", PhoneUtils.normalize("*100#"))
        assertEquals("79991234567", PhoneUtils.digitsOnly("+7 (999) 123-45-67"))

        assertEquals("+7 999 123-45-67", PhoneUtils.formatNumber("+79991234567"))
        assertEquals("8 999 123-45-67", PhoneUtils.formatNumber("89991234567"))
        assertEquals("999 123-45-67", PhoneUtils.formatNumber("9991234567"))
        assertEquals("*100#", PhoneUtils.formatNumber("*100#"))
    }

    @Test
    fun convertsLatinAndCyrillicTextToT9Digits() {
        assertEquals("2539", PhoneUtils.toT9Digits("Alex"))
        assertEquals("5252", PhoneUtils.toT9Digits("Мама"))
        assertEquals("4225", PhoneUtils.toT9Digits("Иван"))
    }

    @Test
    fun filtersContactsByNameNumberT9AndRanksStarredHigher() {
        val contacts = listOf(
            ContactEntry(1L, "k1", "Мама", "+79991112233", "+79991112233", starred = true),
            ContactEntry(2L, "k2", "Максим", "+79994445566", "+79994445566", starred = false),
            ContactEntry(3L, "k3", "Alex Work", "+79035550199", "+79035550199", starred = false),
            ContactEntry(4L, "k4", "Анна", "+79161234567", "+79161234567", starred = true)
        )

        // Name search (starred ranks above non-starred on same prefix)
        val byName = PhoneUtils.filterContacts(contacts, "ма")
        assertEquals(listOf("Мама", "Максим"), byName.map { it.name })

        // Number substring search
        val byNum = PhoneUtils.filterContacts(contacts, "55501")
        assertEquals(listOf("Alex Work"), byNum.map { it.name })

        // Cyrillic T9 search ("5252" -> "Мама")
        val byRuT9 = PhoneUtils.filterContacts(contacts, "5252")
        assertEquals(listOf("Мама"), byRuT9.map { it.name })

        // Latin T9 search ("2539" -> "Alex Work")
        val byLatT9 = PhoneUtils.filterContacts(contacts, "2539")
        assertEquals(listOf("Alex Work"), byLatT9.map { it.name })

        // Blank query returns all up to limit
        assertEquals(2, PhoneUtils.filterContacts(contacts, " ", limit = 2).size)
        assertTrue(PhoneUtils.filterContacts(contacts, "zzzz").isEmpty())
    }

    @Test
    fun formatsDurationAndRelativeTime() {
        assertEquals("0с", PhoneUtils.formatDuration(-5L))
        assertEquals("0с", PhoneUtils.formatDuration(0L))
        assertEquals("45с", PhoneUtils.formatDuration(45L))
        assertEquals("2м", PhoneUtils.formatDuration(120L))
        assertEquals("2м 15с", PhoneUtils.formatDuration(135L))
        assertEquals("1ч 05м", PhoneUtils.formatDuration(3900L))

        val now = 1_700_000_000_000L
        assertEquals("только что", PhoneUtils.formatRelativeTime(now - 20_000L, now))
        assertEquals("5м назад", PhoneUtils.formatRelativeTime(now - 5 * 60_000L, now))
        assertEquals("3ч назад", PhoneUtils.formatRelativeTime(now - 3 * 3_600_000L, now))
        assertEquals("вчера", PhoneUtils.formatRelativeTime(now - 26 * 3_600_000L, now))
        assertEquals("4д назад", PhoneUtils.formatRelativeTime(now - 4 * 86_400_000L, now))
    }
}
