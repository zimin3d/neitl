package com.neitl.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRepositorySearchTest {

    private val apps = listOf(
        AppItem("org.telegram.messenger", "Telegram"),
        AppItem("com.android.chrome", "Chrome"),
        AppItem("com.google.android.dialer", "Phone"),
        AppItem("com.whatsapp", "WhatsApp"),
        AppItem("com.example.teleprompter", "Teleprompter"),
        AppItem("com.example.mytele", "My Tele Notes")
    )

    @Test
    fun prioritizesPrefixMatchesAndRanksByLaunchCount() {
        val counts = mapOf(
            "com.example.teleprompter" to 10,
            "org.telegram.messenger" to 3,
            "com.example.mytele" to 50
        )

        val res = AppRepository.filterAndRank(apps, "tele", { counts[it] ?: 0 }, limit = 8)
        // Prefix matches come before substring matches even when substring has higher launch count
        assertEquals(
            listOf("com.example.teleprompter", "org.telegram.messenger", "com.example.mytele"),
            res.map { it.packageName }
        )
    }

    @Test
    fun matchesPackageNameCaseInsensitivelyAndRespectsLimit() {
        val res = AppRepository.filterAndRank(apps, "DIALER", { 0 }, limit = 5)
        assertEquals(listOf("com.google.android.dialer"), res.map { it.packageName })

        val limited = AppRepository.filterAndRank(apps, "a", { 0 }, limit = 2)
        assertEquals(2, limited.size)
    }

    @Test
    fun returnsEmptyForBlankQueryOrZeroLimit() {
        assertTrue(AppRepository.filterAndRank(apps, "   ", { 0 }).isEmpty())
        assertTrue(AppRepository.filterAndRank(apps, "tele", { 0 }, limit = 0).isEmpty())
    }
}
