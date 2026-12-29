package com.neitl.launcher.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsParentalAndTypographyTest {

    private class InMemorySharedPreferences : SharedPreferences {
        val map = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(k: String?, v: String?) = apply { if (k != null) map[k] = v }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) map[k] = v }
            override fun putInt(k: String?, v: Int) = apply { if (k != null) map[k] = v }
            override fun putLong(k: String?, v: Long) = apply { if (k != null) map[k] = v }
            override fun putFloat(k: String?, v: Float) = apply { if (k != null) map[k] = v }
            override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) map[k] = v }
            override fun remove(k: String?) = apply { map.remove(k) }
            override fun clear() = apply { map.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Test
    fun fontScaleAndBoldPersistAndClamp() {
        val prefs = Prefs(InMemorySharedPreferences()) { 1000L }
        assertEquals(1.0f, prefs.getFontScale(), 0.001f)
        assertFalse(prefs.isBoldText())

        prefs.setFontScale(1.3f)
        prefs.setBoldText(true)
        assertEquals(1.3f, prefs.getFontScale(), 0.001f)
        assertTrue(prefs.isBoldText())

        prefs.setFontScale(9.9f)
        assertEquals(1.6f, prefs.getFontScale(), 0.001f)
    }

    @Test
    fun masterPasswordHashesVerifiesAndLocksOutAfterFiveFails() {
        var clock = 10_000L
        val prefs = Prefs(InMemorySharedPreferences()) { clock }
        assertFalse(prefs.hasMasterPassword())

        prefs.setMasterPassword("parent1234")
        assertTrue(prefs.hasMasterPassword())
        assertTrue(prefs.verifyMasterPassword("parent1234"))
        assertFalse(prefs.verifyMasterPassword("wrong"))

        repeat(4) { assertEquals(0, prefs.recordMasterFailure()) }
        val lockSec = prefs.recordMasterFailure()
        assertTrue(lockSec in 29..30)

        clock += 31_000L
        assertEquals(0, prefs.getMasterLockoutRemainingSeconds())

        prefs.clearMasterPassword()
        assertFalse(prefs.hasMasterPassword())
    }

    @Test
    fun hiddenAppsAndSystemSettingsBlockingWork() {
        val prefs = Prefs(InMemorySharedPreferences()) { 1000L }
        assertFalse(prefs.isPackageBlocked("com.roblox.client"))
        assertFalse(prefs.isPackageBlocked("com.android.settings"))

        assertTrue(prefs.toggleHiddenApp("com.roblox.client"))
        assertTrue(prefs.isPackageBlocked("com.roblox.client"))

        prefs.setBlockSystemSettingsEnabled(true)
        assertTrue(prefs.isPackageBlocked("com.android.settings"))
        assertTrue(prefs.isPackageBlocked("com.android.tv.settings"))
        assertFalse(prefs.isPackageBlocked("com.neitl.clock"))

        assertFalse(prefs.toggleHiddenApp("com.roblox.client"))
        assertFalse(prefs.isPackageBlocked("com.roblox.client"))
    }

    @Test
    fun whitelistModeBlocksEverythingExceptAllowedAndOtherLaunchers() {
        val prefs = Prefs(InMemorySharedPreferences(), { 1000L }, { 14 })
        val otherLaunchers = setOf("com.DDU.launcher")

        prefs.setAllowedApps(setOf("com.neitl.phone", "com.neitl.sms", "com.android.settings"))
        prefs.setWhitelistModeEnabled(true)

        assertFalse(prefs.isPackageBlocked("com.neitl.phone", otherLaunchers))
        assertFalse(prefs.isPackageBlocked("com.neitl.sms", otherLaunchers))
        assertTrue(prefs.isPackageBlocked("com.roblox.client", otherLaunchers))
        assertTrue(prefs.isPackageBlocked("com.DDU.launcher", otherLaunchers))

        prefs.setBlockSystemSettingsEnabled(true)
        assertTrue(prefs.isPackageBlocked("com.android.settings", otherLaunchers))
    }

    @Test
    fun quietHoursOvernightAndDaytimeScheduleWork() {
        var hour = 22
        val prefs = Prefs(InMemorySharedPreferences(), { 1000L }, { hour })
        prefs.setQuietHoursStart(21)
        prefs.setQuietHoursEnd(7)
        prefs.setQuietHoursAllowedApps(setOf("com.neitl.phone", "com.neitl.clock"))
        prefs.setQuietHoursEnabled(true)

        // 22:00 -> inside 21:00..07:00
        assertTrue(prefs.isQuietHoursActiveNow())
        assertFalse(prefs.isPackageBlocked("com.neitl.phone"))
        assertTrue(prefs.isPackageBlocked("com.youtube.app"))

        // 06:00 -> still inside
        hour = 6
        assertTrue(prefs.isQuietHoursActiveNow())
        assertTrue(prefs.isPackageBlocked("com.youtube.app"))

        // 07:00 -> outside
        hour = 7
        assertFalse(prefs.isQuietHoursActiveNow())
        assertFalse(prefs.isPackageBlocked("com.youtube.app"))

        // Daytime range 13:00..15:00
        prefs.setQuietHoursStart(13)
        prefs.setQuietHoursEnd(15)
        hour = 14
        assertTrue(prefs.isQuietHoursActiveNow())
        hour = 15
        assertFalse(prefs.isQuietHoursActiveNow())
    }

    @Test
    fun speedDialContactsPersistAndCapAtMax() {
        val prefs = Prefs(InMemorySharedPreferences(), { 1000L }, { 12 })
        val entries = (1..8).map { i ->
            SpeedDialEntry(id = i.toLong(), name = "Контакт $i", number = "+7900000000$i")
        }
        prefs.saveSpeedDialContacts(entries)
        val loaded = prefs.getSpeedDialContacts()
        assertEquals(Prefs.MAX_SPEED_DIAL, loaded.size)
        assertEquals("Контакт 1", loaded.first().name)
        assertEquals("+79000000001", loaded.first().number)
    }

    @Test
    fun settingsJsonExportImportRoundTripExcludesSecrets() {
        val src = Prefs(InMemorySharedPreferences(), { 1000L }, { 12 })
        src.setFontScale(1.3f)
        src.setBoldText(true)
        src.setMasterPassword("secret9999")
        src.setWhitelistModeEnabled(true)
        src.setAllowedApps(setOf("com.neitl.phone", "com.neitl.sms"))
        src.setQuietHoursEnabled(true)
        src.setQuietHoursStart(22)
        src.setQuietHoursEnd(8)
        src.setQuietHoursAllowedApps(setOf("com.neitl.phone"))
        src.setBlockSystemSettingsEnabled(true)
        src.saveSpeedDialContacts(listOf(SpeedDialEntry(1L, "Мама", "+79991112233")))

        val json = src.exportSettingsJson()
        assertFalse(json.contains("secret9999"))
        assertFalse(json.contains("master_secret"))

        val dst = Prefs(InMemorySharedPreferences(), { 1000L }, { 12 })
        assertTrue(dst.importSettingsJson(json))
        assertEquals(1.3f, dst.getFontScale(), 0.001f)
        assertTrue(dst.isBoldText())
        assertFalse(dst.hasMasterPassword())
        assertTrue(dst.isWhitelistModeEnabled())
        assertEquals(setOf("com.neitl.phone", "com.neitl.sms"), dst.getAllowedApps())
        assertTrue(dst.isQuietHoursEnabled())
        assertEquals(22, dst.getQuietHoursStart())
        assertEquals(8, dst.getQuietHoursEnd())
        assertTrue(dst.isBlockSystemSettingsEnabled())
        assertEquals("Мама", dst.getSpeedDialContacts().first().name)

        assertFalse(dst.importSettingsJson("{\"format\":\"unknown\"}"))
    }

    @Test
    fun quietHoursPauseAndHiddenOverrideWhitelistWork() {
        var nowMs = 1_000_000L
        val prefs = Prefs(InMemorySharedPreferences(), { 1000L }, { 22 }, { nowMs })
        prefs.setQuietHoursStart(21)
        prefs.setQuietHoursEnd(7)
        prefs.setQuietHoursAllowedApps(setOf("com.neitl.phone"))
        prefs.setQuietHoursEnabled(true)

        assertTrue(prefs.isQuietHoursActiveNow())
        assertTrue(prefs.isPackageBlocked("com.youtube.app"))

        prefs.pauseQuietHoursForMinutes(30)
        assertTrue(prefs.isQuietHoursPaused())
        assertEquals(30, prefs.getQuietHoursPauseRemainingMinutes())
        assertFalse(prefs.isQuietHoursActiveNow())
        assertFalse(prefs.isPackageBlocked("com.youtube.app"))

        // After 31 minutes pause expires automatically
        nowMs += 31 * 60_000L
        assertFalse(prefs.isQuietHoursPaused())
        assertTrue(prefs.isQuietHoursActiveNow())
        assertTrue(prefs.isPackageBlocked("com.youtube.app"))

        // Explicit hide overrides whitelist
        prefs.setQuietHoursEnabled(false)
        prefs.setAllowedApps(setOf("com.neitl.phone", "com.game.app"))
        prefs.setWhitelistModeEnabled(true)
        assertFalse(prefs.isPackageBlocked("com.game.app"))
        prefs.toggleHiddenApp("com.game.app")
        assertTrue(prefs.isPackageBlocked("com.game.app"))
    }
}
