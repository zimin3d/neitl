package com.neitl.launcher.data

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.SharedPreferences
import android.os.SystemClock
import com.neitl.launcher.ui.ThemeId
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Calendar
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Prefs internal constructor(
    private val sp: SharedPreferences,
    private val elapsedRealtimeMs: () -> Long,
    private val currentHourProvider: () -> Int,
    private val currentTimeMs: () -> Long = { System.currentTimeMillis() }
) {
    internal constructor(
        sp: SharedPreferences,
        elapsedRealtimeMs: () -> Long
    ) : this(sp, elapsedRealtimeMs, { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }, { System.currentTimeMillis() })

    constructor(context: Context) : this(
        context.getSharedPreferences("neitl_prefs", Context.MODE_PRIVATE),
        { SystemClock.elapsedRealtime() },
        { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
        { System.currentTimeMillis() }
    )

    fun getBlockOrder(): List<BlockType> {
        val raw = sp.getString(KEY_BLOCK_ORDER, null) ?: return BlockType.DEFAULT_ORDER
        val parsed = raw.split(",").mapNotNull { BlockType.fromId(it.trim()) }
        val missing = BlockType.DEFAULT_ORDER.filter { it !in parsed }
        return parsed + missing
    }

    fun setBlockOrder(order: List<BlockType>) {
        sp.edit().putString(KEY_BLOCK_ORDER, order.joinToString(",") { it.id }).apply()
    }

    fun getDisabledBlocks(): Set<BlockType> {
        val raw = sp.getString(KEY_DISABLED_BLOCKS, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull { BlockType.fromId(it.trim()) }.toSet()
    }

    fun isBlockEnabled(type: BlockType): Boolean = type !in getDisabledBlocks()

    fun setBlockEnabled(type: BlockType, enabled: Boolean) {
        val current = getDisabledBlocks().toMutableSet()
        if (enabled) current.remove(type) else current.add(type)
        sp.edit().putString(KEY_DISABLED_BLOCKS, current.joinToString(",") { it.id }).apply()
    }

    fun getVisibleBlocks(): List<BlockType> {
        val disabled = getDisabledBlocks()
        return getBlockOrder().filter { it !in disabled }
    }

    fun getCollapsedBlocks(): Set<BlockType> {
        val raw = sp.getString(KEY_COLLAPSED_BLOCKS, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull { BlockType.fromId(it.trim()) }.toSet()
    }

    fun isBlockCollapsed(type: BlockType): Boolean = type in getCollapsedBlocks()

    fun toggleBlockCollapsed(type: BlockType): Boolean {
        val set = getCollapsedBlocks().toMutableSet()
        val nowCollapsed = if (type in set) {
            set.remove(type)
            false
        } else {
            set.add(type)
            true
        }
        sp.edit().putString(KEY_COLLAPSED_BLOCKS, set.joinToString(",") { it.id }).apply()
        return nowCollapsed
    }

    fun getRightColumnBlocks(): Set<BlockType> {
        val raw = sp.getString(KEY_RIGHT_COLUMN_BLOCKS, null)
            ?: return DEFAULT_RIGHT_COLUMN
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull { BlockType.fromId(it.trim()) }.toSet()
    }

    fun setBlockColumn(type: BlockType, rightColumn: Boolean) {
        val set = getRightColumnBlocks().toMutableSet()
        if (rightColumn) set.add(type) else set.remove(type)
        sp.edit().putString(KEY_RIGHT_COLUMN_BLOCKS, set.joinToString(",") { it.id }).apply()
    }

    fun moveBlockTo(source: BlockType, target: BlockType) {
        if (source == target) return
        val order = getBlockOrder().toMutableList()
        val fromIdx = order.indexOf(source)
        val toIdx = order.indexOf(target)
        if (fromIdx < 0 || toIdx < 0) return
        order.removeAt(fromIdx)
        order.add(toIdx, source)
        setBlockOrder(order)
    }

    fun getFavorites(): List<String> {
        val raw = sp.getString(KEY_FAVORITES, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun hasInitializedFavorites(): Boolean = sp.contains(KEY_FAVORITES)

    fun setFavorites(packages: List<String>) {
        sp.edit().putString(KEY_FAVORITES, packages.distinct().joinToString(",")).apply()
    }

    fun toggleFavorite(packageName: String): Boolean {
        val list = getFavorites().toMutableList()
        val added = if (packageName in list) {
            list.remove(packageName)
            false
        } else {
            list.add(packageName)
            true
        }
        setFavorites(list)
        return added
    }

    fun recordLaunch(packageName: String) {
        val key = "use_$packageName"
        sp.edit().putInt(key, sp.getInt(key, 0) + 1).apply()
    }

    fun getLaunchCount(packageName: String): Int = sp.getInt("use_$packageName", 0)

    fun showIcons(): Boolean = sp.getBoolean(KEY_SHOW_ICONS, true)

    fun setShowIcons(show: Boolean) {
        sp.edit().putBoolean(KEY_SHOW_ICONS, show).apply()
    }

    fun getFontScale(): Float = sp.getFloat(KEY_FONT_SCALE, 1.0f).coerceIn(0.85f, 1.6f)

    fun setFontScale(scale: Float) {
        sp.edit().putFloat(KEY_FONT_SCALE, scale.coerceIn(0.85f, 1.6f)).apply()
    }

    fun isBoldText(): Boolean = sp.getBoolean(KEY_BOLD_TEXT, false)

    fun setBoldText(bold: Boolean) {
        sp.edit().putBoolean(KEY_BOLD_TEXT, bold).apply()
    }

    fun getHiddenApps(): Set<String> {
        val raw = sp.getString(KEY_HIDDEN_APPS, null) ?: return emptySet()
        if (raw.isBlank()) return emptySet()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setHiddenApps(packages: Set<String>) {
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        sp.edit().putString(KEY_HIDDEN_APPS, clean.joinToString(",")).apply()
    }

    fun toggleHiddenApp(packageName: String): Boolean {
        val set = getHiddenApps().toMutableSet()
        val nowHidden = if (packageName in set) {
            set.remove(packageName)
            false
        } else {
            set.add(packageName)
            true
        }
        setHiddenApps(set)
        return nowHidden
    }

    fun isAppHidden(packageName: String): Boolean = packageName in getHiddenApps()

    fun isBlockSystemSettingsEnabled(): Boolean = sp.getBoolean(KEY_BLOCK_SYSTEM_SETTINGS, false)

    fun setBlockSystemSettingsEnabled(enabled: Boolean) {
        sp.edit().putBoolean(KEY_BLOCK_SYSTEM_SETTINGS, enabled).apply()
    }

    fun isWhitelistModeEnabled(): Boolean = sp.getBoolean(KEY_WHITELIST_ENABLED, false)

    fun setWhitelistModeEnabled(enabled: Boolean) {
        sp.edit().putBoolean(KEY_WHITELIST_ENABLED, enabled).apply()
    }

    fun getAllowedApps(): Set<String> {
        val raw = sp.getString(KEY_ALLOWED_APPS, null) ?: return emptySet()
        if (raw.isBlank()) return emptySet()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setAllowedApps(packages: Set<String>) {
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        sp.edit().putString(KEY_ALLOWED_APPS, clean.joinToString(",")).apply()
    }

    fun isQuietHoursEnabled(): Boolean = sp.getBoolean(KEY_QUIET_HOURS_ENABLED, false)

    fun setQuietHoursEnabled(enabled: Boolean) {
        sp.edit().putBoolean(KEY_QUIET_HOURS_ENABLED, enabled).apply()
    }

    fun getQuietHoursStart(): Int = sp.getInt(KEY_QUIET_HOURS_START, DEFAULT_QUIET_START).coerceIn(0, 23)

    fun setQuietHoursStart(hour: Int) {
        sp.edit().putInt(KEY_QUIET_HOURS_START, hour.coerceIn(0, 23)).apply()
    }

    fun getQuietHoursEnd(): Int = sp.getInt(KEY_QUIET_HOURS_END, DEFAULT_QUIET_END).coerceIn(0, 23)

    fun setQuietHoursEnd(hour: Int) {
        sp.edit().putInt(KEY_QUIET_HOURS_END, hour.coerceIn(0, 23)).apply()
    }

    fun getQuietHoursAllowedApps(): Set<String> {
        val raw = sp.getString(KEY_QUIET_HOURS_APPS, null) ?: return emptySet()
        if (raw.isBlank()) return emptySet()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setQuietHoursAllowedApps(packages: Set<String>) {
        val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        sp.edit().putString(KEY_QUIET_HOURS_APPS, clean.joinToString(",")).apply()
    }

    fun isQuietHoursPaused(): Boolean {
        val until = sp.getLong(KEY_QUIET_PAUSE_UNTIL_MS, 0L)
        if (until <= 0L) return false
        if (currentTimeMs() >= until) {
            sp.edit().putLong(KEY_QUIET_PAUSE_UNTIL_MS, 0L).apply()
            return false
        }
        return true
    }

    fun getQuietHoursPauseRemainingMinutes(): Int {
        val until = sp.getLong(KEY_QUIET_PAUSE_UNTIL_MS, 0L)
        val remMs = until - currentTimeMs()
        if (remMs <= 0L) return 0
        return ((remMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    fun pauseQuietHoursForMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 240)
        sp.edit().putLong(KEY_QUIET_PAUSE_UNTIL_MS, currentTimeMs() + clamped * 60_000L).apply()
    }

    fun clearQuietHoursPause() {
        sp.edit().putLong(KEY_QUIET_PAUSE_UNTIL_MS, 0L).apply()
    }

    fun isQuietHoursActiveNow(hour: Int = currentHourProvider()): Boolean {
        if (!isQuietHoursEnabled()) return false
        if (isQuietHoursPaused()) return false
        val h = hour.coerceIn(0, 23)
        val start = getQuietHoursStart()
        val end = getQuietHoursEnd()
        return when {
            start == end -> true
            start < end -> h in start until end
            else -> h >= start || h < end
        }
    }

    fun formatQuietHoursRange(): String =
        String.format("%02d:00 – %02d:00", getQuietHoursStart(), getQuietHoursEnd())

    fun isParentalControlActive(): Boolean =
        hasMasterPassword() || isWhitelistModeEnabled() || isBlockSystemSettingsEnabled() || isQuietHoursEnabled()

    fun isPackageBlocked(
        packageName: String,
        otherLaunchers: Set<String> = emptySet(),
        currentHour: Int = currentHourProvider()
    ): Boolean {
        if (isBlockSystemSettingsEnabled() && packageName in SYSTEM_SETTINGS_PACKAGES) return true
        if (isParentalControlActive() && packageName in otherLaunchers) return true
        if (isAppHidden(packageName)) return true
        if (isQuietHoursActiveNow(currentHour)) {
            return packageName !in getQuietHoursAllowedApps()
        }
        if (isWhitelistModeEnabled()) {
            return packageName !in getAllowedApps()
        }
        return false
    }

    fun hasMasterPassword(): Boolean = !sp.getString(KEY_MASTER_SECRET, null).isNullOrEmpty()

    fun setMasterPassword(rawPassword: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val derived = pbkdf2(rawPassword, salt)
        val encoder = Base64.getEncoder()
        val encoded = "v2:${encoder.encodeToString(salt)}:${encoder.encodeToString(derived)}"
        sp.edit()
            .putString(KEY_MASTER_SECRET, encoded)
            .putInt(KEY_MASTER_FAILS, 0)
            .putLong(KEY_MASTER_UNTIL_ELAPSED, 0L)
            .apply()
    }

    fun clearMasterPassword() {
        sp.edit()
            .remove(KEY_MASTER_SECRET)
            .putInt(KEY_MASTER_FAILS, 0)
            .putLong(KEY_MASTER_UNTIL_ELAPSED, 0L)
            .apply()
    }

    fun verifyMasterPassword(candidate: String): Boolean {
        val stored = sp.getString(KEY_MASTER_SECRET, null)
        if (stored.isNullOrEmpty() || !stored.startsWith("v2:")) return false
        val parts = stored.split(":")
        if (parts.size != 3) return false
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(parts[1])
            val expected = decoder.decode(parts[2])
            val actual = pbkdf2(candidate, salt)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    fun getMasterLockoutRemainingSeconds(): Int {
        val until = sp.getLong(KEY_MASTER_UNTIL_ELAPSED, 0L)
        if (until <= 0L) return 0
        val remMs = until - elapsedRealtimeMs()
        if (remMs > LOCKOUT_DURATION_MS) {
            sp.edit().putLong(KEY_MASTER_UNTIL_ELAPSED, 0L).apply()
            return 0
        }
        return if (remMs > 0L) ((remMs + 999L) / 1000L).toInt() else 0
    }

    fun recordMasterFailure(): Int {
        val fails = sp.getInt(KEY_MASTER_FAILS, 0) + 1
        val editor = sp.edit().putInt(KEY_MASTER_FAILS, fails)
        if (fails >= MAX_LOCK_FAILS) {
            editor.putLong(KEY_MASTER_UNTIL_ELAPSED, elapsedRealtimeMs() + LOCKOUT_DURATION_MS)
            editor.putInt(KEY_MASTER_FAILS, 0)
        }
        editor.apply()
        return getMasterLockoutRemainingSeconds()
    }

    fun clearMasterFailures() {
        sp.edit()
            .putInt(KEY_MASTER_FAILS, 0)
            .putLong(KEY_MASTER_UNTIL_ELAPSED, 0L)
            .apply()
    }

    fun isLockScreenEnabled(): Boolean = sp.getBoolean(KEY_LOCK_SCREEN, false)

    fun setLockScreenEnabled(enabled: Boolean) {
        sp.edit().putBoolean(KEY_LOCK_SCREEN, enabled).apply()
    }

    fun getLockType(): LockType = LockType.fromId(sp.getString(KEY_LOCK_TYPE, LockType.SWIPE.id))

    fun setLockType(type: LockType) {
        sp.edit().putString(KEY_LOCK_TYPE, type.id).apply()
    }

    fun getPinLength(): Int = sp.getInt(KEY_LOCK_PIN_LENGTH, 0)

    fun setLockSecret(rawSecret: String, pinLength: Int? = null) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val derived = pbkdf2(rawSecret, salt)
        val encoder = Base64.getEncoder()
        val encoded = "v2:${encoder.encodeToString(salt)}:${encoder.encodeToString(derived)}"
        val editor = sp.edit()
            .putString(KEY_LOCK_SECRET, encoded)
            .putInt(KEY_LOCK_FAILS, 0)
            .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
            .remove(KEY_LOCK_UNTIL_LEGACY)
        if (pinLength != null && pinLength > 0) {
            editor.putInt(KEY_LOCK_PIN_LENGTH, pinLength)
        } else {
            editor.remove(KEY_LOCK_PIN_LENGTH)
        }
        editor.apply()
    }

    fun verifyLockSecret(candidate: String): Boolean {
        val stored = sp.getString(KEY_LOCK_SECRET, null)
        if (stored.isNullOrEmpty()) return false
        return if (stored.startsWith("v2:")) {
            val parts = stored.split(":")
            if (parts.size != 3) return false
            try {
                val decoder = Base64.getDecoder()
                val salt = decoder.decode(parts[1])
                val expected = decoder.decode(parts[2])
                val actual = pbkdf2(candidate, salt)
                MessageDigest.isEqual(expected, actual)
            } catch (_: Exception) {
                false
            }
        } else {
            val ok = MessageDigest.isEqual(
                stored.toByteArray(Charsets.UTF_8),
                legacySha256(candidate).toByteArray(Charsets.UTF_8)
            )
            if (ok) {
                val len = if (getLockType() == LockType.PIN) candidate.length else null
                setLockSecret(candidate, pinLength = len)
            }
            ok
        }
    }

    fun getLockoutRemainingSeconds(): Int {
        val until = sp.getLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
        if (until <= 0L) return 0
        val now = elapsedRealtimeMs()
        val remMs = until - now
        // Guard against monotonic clock reset across device reboot
        if (remMs > LOCKOUT_DURATION_MS) {
            sp.edit().putLong(KEY_LOCK_UNTIL_ELAPSED, 0L).apply()
            return 0
        }
        return if (remMs > 0L) ((remMs + 999L) / 1000L).toInt() else 0
    }

    fun recordLockFailure(): Int {
        val fails = sp.getInt(KEY_LOCK_FAILS, 0) + 1
        val editor = sp.edit().putInt(KEY_LOCK_FAILS, fails)
        if (fails >= MAX_LOCK_FAILS) {
            editor.putLong(KEY_LOCK_UNTIL_ELAPSED, elapsedRealtimeMs() + LOCKOUT_DURATION_MS)
            editor.putInt(KEY_LOCK_FAILS, 0)
        }
        editor.apply()
        return getLockoutRemainingSeconds()
    }

    fun clearLockFailures() {
        sp.edit()
            .putInt(KEY_LOCK_FAILS, 0)
            .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
            .remove(KEY_LOCK_UNTIL_LEGACY)
            .apply()
    }

    fun hasLockSecret(): Boolean = !sp.getString(KEY_LOCK_SECRET, null).isNullOrEmpty()

    fun getThemeId(): ThemeId = ThemeId.fromId(sp.getString(KEY_THEME, ThemeId.OLED.id))

    fun setThemeId(theme: ThemeId) {
        sp.edit().putString(KEY_THEME, theme.id).apply()
    }

    fun getWeatherCity(): String = sp.getString(KEY_WEATHER_CITY, DEFAULT_WEATHER_CITY) ?: DEFAULT_WEATHER_CITY

    fun getWeatherLat(): Double =
        sp.getString(KEY_WEATHER_LAT, null)?.toDoubleOrNull() ?: DEFAULT_WEATHER_LAT

    fun getWeatherLon(): Double =
        sp.getString(KEY_WEATHER_LON, null)?.toDoubleOrNull() ?: DEFAULT_WEATHER_LON

    fun setWeatherLocation(city: String, lat: Double, lon: Double) {
        sp.edit()
            .putString(KEY_WEATHER_CITY, city.trim().ifEmpty { DEFAULT_WEATHER_CITY })
            .putString(KEY_WEATHER_LAT, lat.toString())
            .putString(KEY_WEATHER_LON, lon.toString())
            .remove(KEY_WEATHER_CACHE_JSON)
            .putLong(KEY_WEATHER_CACHE_TIME, 0L)
            .apply()
    }

    fun getCachedWeatherJson(): String? = sp.getString(KEY_WEATHER_CACHE_JSON, null)

    fun getCachedWeatherTimeMs(): Long = sp.getLong(KEY_WEATHER_CACHE_TIME, 0L)

    fun saveCachedWeather(rawJson: String, fetchedAtMs: Long) {
        sp.edit()
            .putString(KEY_WEATHER_CACHE_JSON, rawJson)
            .putLong(KEY_WEATHER_CACHE_TIME, fetchedAtMs)
            .apply()
    }

    private fun pbkdf2(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, 65_536, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun legacySha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun getFolders(): List<FolderItem> {
        val raw = sp.getString(KEY_FOLDERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val pkgsArr = obj.optJSONArray("packages") ?: JSONArray()
                    val pkgs = buildList(pkgsArr.length()) {
                        for (j in 0 until pkgsArr.length()) {
                            val p = pkgsArr.optString(j, "")
                            if (p.isNotEmpty()) add(p)
                        }
                    }
                    val name = obj.optString("name", "").trim()
                    if (name.isNotEmpty()) {
                        add(
                            FolderItem(
                                id = obj.optString("id", "f_$i"),
                                name = name,
                                packages = pkgs
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveFolders(folders: List<FolderItem>) {
        val arr = JSONArray()
        folders.forEach { folder ->
            val pkgsArr = JSONArray()
            folder.packages.distinct().forEach { pkgsArr.put(it) }
            arr.put(
                JSONObject().apply {
                    put("id", folder.id)
                    put("name", folder.name)
                    put("packages", pkgsArr)
                }
            )
        }
        sp.edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }

    fun getWidgets(): List<WidgetEntry> {
        val raw = sp.getString(KEY_WIDGETS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optInt("id", -1)
                    val h = obj.optInt("heightDp", 180).coerceIn(90, 460)
                    if (id >= 0) add(WidgetEntry(appWidgetId = id, heightDp = h))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveWidgets(widgets: List<WidgetEntry>) {
        val arr = JSONArray()
        widgets.forEach { w ->
            arr.put(
                JSONObject().apply {
                    put("id", w.appWidgetId)
                    put("heightDp", w.heightDp)
                }
            )
        }
        sp.edit().putString(KEY_WIDGETS, arr.toString()).apply()
    }

    fun getOrientationMode(): String = sp.getString(KEY_ORIENTATION_MODE, ORIENTATION_AUTO) ?: ORIENTATION_AUTO

    fun setOrientationMode(mode: String) {
        sp.edit().putString(KEY_ORIENTATION_MODE, mode).apply()
    }

    fun applyOrientation(activity: Activity) {
        val target = when (getOrientationMode()) {
            ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation != target) {
            activity.requestedOrientation = target
        }
    }

    fun getNotes(): List<NoteItem> {
        val raw = sp.getString(KEY_NOTES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        NoteItem(
                            id = obj.optLong("id", i.toLong()),
                            text = obj.optString("text", ""),
                            done = obj.optBoolean("done", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveNotes(notes: List<NoteItem>) {
        val arr = JSONArray()
        notes.forEach { note ->
            arr.put(
                JSONObject().apply {
                    put("id", note.id)
                    put("text", note.text)
                    put("done", note.done)
                }
            )
        }
        sp.edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    fun getSpeedDialContacts(): List<SpeedDialEntry> {
        val raw = sp.getString(KEY_SPEED_DIAL, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name", "").trim()
                    val number = obj.optString("number", "").trim()
                    if (name.isNotEmpty() && number.isNotEmpty()) {
                        add(
                            SpeedDialEntry(
                                id = obj.optLong("id", i.toLong()),
                                name = name,
                                number = number
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSpeedDialContacts(contacts: List<SpeedDialEntry>) {
        val arr = JSONArray()
        contacts.take(MAX_SPEED_DIAL).forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("name", entry.name.trim())
                    put("number", entry.number.trim())
                }
            )
        }
        sp.edit().putString(KEY_SPEED_DIAL, arr.toString()).apply()
    }

    /**
     * Exports launcher configuration as human-readable JSON for transferring between devices.
     * Password hashes and lockout counters are intentionally excluded for security.
     */
    fun exportSettingsJson(): String {
        val root = JSONObject()
        root.put("format", "neitl_backup_v1")
        root.put("theme", getThemeId().id)
        root.put("fontScale", getFontScale().toDouble())
        root.put("boldText", isBoldText())
        root.put("showIcons", showIcons())
        root.put("orientation", getOrientationMode())
        root.put("blockOrder", JSONArray(getBlockOrder().map { it.id }))
        root.put("disabledBlocks", JSONArray(getDisabledBlocks().map { it.id }))
        root.put("collapsedBlocks", JSONArray(getCollapsedBlocks().map { it.id }))
        root.put("rightColumnBlocks", JSONArray(getRightColumnBlocks().map { it.id }))
        root.put("favorites", JSONArray(getFavorites()))
        root.put("folders", JSONArray(sp.getString(KEY_FOLDERS, "[]") ?: "[]"))
        root.put("notes", JSONArray(sp.getString(KEY_NOTES, "[]") ?: "[]"))
        root.put("speedDial", JSONArray(sp.getString(KEY_SPEED_DIAL, "[]") ?: "[]"))
        root.put("hiddenApps", JSONArray(getHiddenApps().sorted()))
        root.put("whitelistEnabled", isWhitelistModeEnabled())
        root.put("allowedApps", JSONArray(getAllowedApps().sorted()))
        root.put("quietHoursEnabled", isQuietHoursEnabled())
        root.put("quietHoursStart", getQuietHoursStart())
        root.put("quietHoursEnd", getQuietHoursEnd())
        root.put("quietHoursApps", JSONArray(getQuietHoursAllowedApps().sorted()))
        root.put("blockSystemSettings", isBlockSystemSettingsEnabled())
        root.put("weatherCity", getWeatherCity())
        root.put("weatherLat", getWeatherLat())
        root.put("weatherLon", getWeatherLon())
        return root.toString(2)
    }

    fun importSettingsJson(rawJson: String): Boolean {
        return try {
            val root = JSONObject(rawJson)
            if (root.optString("format") != "neitl_backup_v1") return false

            if (root.has("theme")) setThemeId(ThemeId.fromId(root.optString("theme")))
            if (root.has("fontScale")) setFontScale(root.optDouble("fontScale", 1.0).toFloat())
            if (root.has("boldText")) setBoldText(root.optBoolean("boldText", false))
            if (root.has("showIcons")) setShowIcons(root.optBoolean("showIcons", true))
            if (root.has("orientation")) setOrientationMode(root.optString("orientation", ORIENTATION_AUTO))

            root.optJSONArray("blockOrder")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { BlockType.fromId(arr.optString(it)) }
                if (list.isNotEmpty()) setBlockOrder(list)
            }
            root.optJSONArray("disabledBlocks")?.let { arr ->
                val disabled = (0 until arr.length()).mapNotNull { BlockType.fromId(arr.optString(it)) }.toSet()
                BlockType.entries.forEach { setBlockEnabled(it, it !in disabled) }
            }
            root.optJSONArray("collapsedBlocks")?.let { arr ->
                val ids = (0 until arr.length()).mapNotNull { BlockType.fromId(arr.optString(it))?.id }
                sp.edit().putString(KEY_COLLAPSED_BLOCKS, ids.joinToString(",")).apply()
            }
            root.optJSONArray("rightColumnBlocks")?.let { arr ->
                val ids = (0 until arr.length()).mapNotNull { BlockType.fromId(arr.optString(it))?.id }
                sp.edit().putString(KEY_RIGHT_COLUMN_BLOCKS, ids.joinToString(",")).apply()
            }
            root.optJSONArray("favorites")?.let { arr ->
                setFavorites((0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } })
            }
            root.optJSONArray("folders")?.let { arr ->
                sp.edit().putString(KEY_FOLDERS, arr.toString()).apply()
            }
            root.optJSONArray("notes")?.let { arr ->
                sp.edit().putString(KEY_NOTES, arr.toString()).apply()
            }
            root.optJSONArray("speedDial")?.let { arr ->
                sp.edit().putString(KEY_SPEED_DIAL, arr.toString()).apply()
            }
            root.optJSONArray("hiddenApps")?.let { arr ->
                setHiddenApps((0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet())
            }
            if (root.has("whitelistEnabled")) setWhitelistModeEnabled(root.optBoolean("whitelistEnabled", false))
            root.optJSONArray("allowedApps")?.let { arr ->
                setAllowedApps((0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet())
            }
            if (root.has("quietHoursEnabled")) setQuietHoursEnabled(root.optBoolean("quietHoursEnabled", false))
            if (root.has("quietHoursStart")) setQuietHoursStart(root.optInt("quietHoursStart", DEFAULT_QUIET_START))
            if (root.has("quietHoursEnd")) setQuietHoursEnd(root.optInt("quietHoursEnd", DEFAULT_QUIET_END))
            root.optJSONArray("quietHoursApps")?.let { arr ->
                setQuietHoursAllowedApps((0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet())
            }
            if (root.has("blockSystemSettings")) setBlockSystemSettingsEnabled(root.optBoolean("blockSystemSettings", false))
            if (root.has("weatherCity") && root.has("weatherLat") && root.has("weatherLon")) {
                setWeatherLocation(
                    root.optString("weatherCity", DEFAULT_WEATHER_CITY),
                    root.optDouble("weatherLat", DEFAULT_WEATHER_LAT),
                    root.optDouble("weatherLon", DEFAULT_WEATHER_LON)
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val KEY_BLOCK_ORDER = "block_order"
        private const val KEY_DISABLED_BLOCKS = "disabled_blocks"
        private const val KEY_COLLAPSED_BLOCKS = "collapsed_blocks"
        private const val KEY_RIGHT_COLUMN_BLOCKS = "right_column_blocks"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_FOLDERS = "folders"
        private const val KEY_WIDGETS = "widgets"
        private const val KEY_NOTES = "notes"
        private const val KEY_SHOW_ICONS = "show_icons"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_BOLD_TEXT = "bold_text"
        private const val KEY_HIDDEN_APPS = "hidden_apps"
        private const val KEY_WHITELIST_ENABLED = "whitelist_enabled"
        private const val KEY_ALLOWED_APPS = "allowed_apps"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_HOURS_START = "quiet_hours_start"
        private const val KEY_QUIET_HOURS_END = "quiet_hours_end"
        private const val KEY_QUIET_HOURS_APPS = "quiet_hours_apps"
        private const val KEY_QUIET_PAUSE_UNTIL_MS = "quiet_hours_pause_until_ms"
        private const val KEY_SPEED_DIAL = "speed_dial_contacts"
        private const val KEY_BLOCK_SYSTEM_SETTINGS = "block_system_settings"
        private const val DEFAULT_QUIET_START = 21
        private const val DEFAULT_QUIET_END = 7
        const val MAX_SPEED_DIAL = 6
        private const val KEY_MASTER_SECRET = "master_secret_hash"
        private const val KEY_MASTER_FAILS = "master_failed_attempts"
        private const val KEY_MASTER_UNTIL_ELAPSED = "master_lockout_until_elapsed_ms"

        val SYSTEM_SETTINGS_PACKAGES: Set<String> = setOf(
            "com.android.settings",
            "com.android.tv.settings",
            "com.slimbox.tv.settings"
        )
        private const val KEY_LOCK_SCREEN = "lock_screen_enabled"
        private const val KEY_LOCK_TYPE = "lock_type"
        private const val KEY_LOCK_SECRET = "lock_secret_hash"
        private const val KEY_LOCK_PIN_LENGTH = "lock_pin_length"
        private const val KEY_LOCK_FAILS = "lock_failed_attempts"
        private const val KEY_LOCK_UNTIL_LEGACY = "lockout_until_ms"
        private const val KEY_LOCK_UNTIL_ELAPSED = "lockout_until_elapsed_ms"
        private const val KEY_THEME = "theme_id"
        private const val KEY_ORIENTATION_MODE = "orientation_mode"
        const val ORIENTATION_AUTO = "auto"
        const val ORIENTATION_PORTRAIT = "portrait"
        const val ORIENTATION_LANDSCAPE = "landscape"
        private const val KEY_WEATHER_CITY = "weather_city"
        private const val KEY_WEATHER_LAT = "weather_lat"
        private const val KEY_WEATHER_LON = "weather_lon"
        private const val KEY_WEATHER_CACHE_JSON = "weather_cache_json"
        private const val KEY_WEATHER_CACHE_TIME = "weather_cache_time_ms"

        private const val DEFAULT_WEATHER_CITY = "Москва"
        private const val DEFAULT_WEATHER_LAT = 55.7558
        private const val DEFAULT_WEATHER_LON = 37.6173

        internal const val MAX_LOCK_FAILS = 5
        internal const val LOCKOUT_DURATION_MS = 30_000L

        private val DEFAULT_RIGHT_COLUMN = setOf(
            BlockType.NOTIFICATIONS,
            BlockType.NOTES,
            BlockType.CALENDAR,
            BlockType.WIDGETS
        )
    }
}
