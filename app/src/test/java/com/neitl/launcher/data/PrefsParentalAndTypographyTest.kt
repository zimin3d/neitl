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
}
