package com.neitl.launcher.data

import android.content.SharedPreferences
import com.neitl.launcher.ui.ThemeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class PrefsTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    @Test
    fun pbkdf2SecretAndPinLengthRoundTrip() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp) { 10_000L }

        assertFalse(prefs.hasLockSecret())
        assertFalse(prefs.verifyLockSecret("1234"))

        prefs.setLockSecret("4829", pinLength = 4)
        assertTrue(prefs.hasLockSecret())
        assertEquals(4, prefs.getPinLength())
        assertTrue(prefs.verifyLockSecret("4829"))
        assertFalse(prefs.verifyLockSecret("4828"))
        assertTrue(sp.getString("lock_secret_hash", "")!!.startsWith("v2:"))
    }

    @Test
    fun legacySha256AutoUpgradesToPbkdf2V2() {
        val sp = InMemorySharedPreferences()
        val legacyHash = MessageDigest.getInstance("SHA-256")
            .digest("secret99".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        sp.edit().putString("lock_secret_hash", legacyHash).apply()

        val prefs = Prefs(sp) { 1_000L }
        assertFalse(prefs.verifyLockSecret("wrong"))
        assertTrue(prefs.verifyLockSecret("secret99"))
        assertTrue(sp.getString("lock_secret_hash", "")!!.startsWith("v2:"))
        assertTrue(prefs.verifyLockSecret("secret99"))
    }

    @Test
    fun monotonicLockoutEnforcesFiveFailuresAndHandlesRebootReset() {
        var elapsed = 100_000L
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp) { elapsed }

        // First 4 failures do not lock out
        repeat(4) {
            assertEquals(0, prefs.recordLockFailure())
        }
        // 5th failure triggers 30s lockout
        assertEquals(30, prefs.recordLockFailure())
        assertEquals(30, prefs.getLockoutRemainingSeconds())

        // Advance monotonic clock by 12.5s -> 18s remaining (ceil)
        elapsed += 12_500L
        assertEquals(18, prefs.getLockoutRemainingSeconds())

        // Simulate device reboot (elapsedRealtime resets to 1_000L, well below until)
        elapsed = 1_000L
        assertEquals(0, prefs.getLockoutRemainingSeconds())

        // Trigger lockout again and let it expire normally
        elapsed = 50_000L
        repeat(5) { prefs.recordLockFailure() }
        assertEquals(30, prefs.getLockoutRemainingSeconds())
        elapsed += 30_001L
        assertEquals(0, prefs.getLockoutRemainingSeconds())
    }

    @Test
    fun blocksFoldersWidgetsNotesAndThemePersistCleanly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp) { 0L }

        assertEquals(BlockType.DEFAULT_ORDER, prefs.getBlockOrder())
        prefs.moveBlockTo(BlockType.NOTES, BlockType.SEARCH)
        assertEquals(BlockType.NOTES, prefs.getBlockOrder()[1])

        prefs.setBlockEnabled(BlockType.MEDIA, false)
        assertFalse(prefs.isBlockEnabled(BlockType.MEDIA))
        assertFalse(BlockType.MEDIA in prefs.getVisibleBlocks())

        assertTrue(prefs.toggleBlockCollapsed(BlockType.CALENDAR))
        assertTrue(prefs.isBlockCollapsed(BlockType.CALENDAR))

        prefs.setThemeId(ThemeId.PAPER)
        assertEquals(ThemeId.PAPER, prefs.getThemeId())

        val folders = listOf(FolderItem("f1", "Work", listOf("com.a", "com.b", "com.a")))
        prefs.saveFolders(folders)
        val loadedFolders = prefs.getFolders()
        assertEquals(1, loadedFolders.size)
        assertEquals(listOf("com.a", "com.b"), loadedFolders[0].packages)

        prefs.saveWidgets(listOf(WidgetEntry(42, 220), WidgetEntry(7, 999)))
        val loadedWidgets = prefs.getWidgets()
        assertEquals(listOf(WidgetEntry(42, 220), WidgetEntry(7, 460)), loadedWidgets)

        prefs.saveNotes(listOf(NoteItem(1L, "Buy milk", false), NoteItem(2L, "Ship v1", true)))
        assertEquals(2, prefs.getNotes().size)
        assertTrue(prefs.getNotes()[1].done)
    }
}
