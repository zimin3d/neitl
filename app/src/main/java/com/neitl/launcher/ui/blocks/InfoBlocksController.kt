package com.neitl.launcher.ui.blocks

import android.app.AlertDialog
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.provider.AlarmClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.neitl.launcher.BuildConfig
import com.neitl.launcher.R
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.MediaState
import com.neitl.launcher.data.WeatherSnapshot
import com.neitl.launcher.provider.MediaProvider
import com.neitl.launcher.provider.SystemStatusProvider
import com.neitl.launcher.provider.WeatherProvider
import com.neitl.launcher.ui.DialerActivity
import com.neitl.launcher.ui.SettingsActivity
import com.neitl.launcher.ui.ThemeManager
import com.neitl.launcher.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

class InfoBlocksController(
    private val ui: UiChrome,
    private val appRepo: AppRepository,
    private val systemProvider: SystemStatusProvider,
    private val mediaProvider: MediaProvider,
    private val bgExecutor: ExecutorService,
    private val mainHandler: Handler,
    private val ruLocale: Locale,
    private val timeFmt: SimpleDateFormat,
    private val dateFmt: SimpleDateFormat,
    private val isTwoColumnProvider: () -> Boolean,
    private val onOpenDrawer: () -> Unit,
    private val onOpenShade: () -> Unit
) {
    // Header refs
    private var clockView: TextView? = null
    private var weatherView: TextView? = null
    private var dateView: TextView? = null
    private var headerBatteryView: TextView? = null
    private var latestWeather: WeatherSnapshot? = null

    // Media refs
    private var mediaRoot: LinearLayout? = null
    private var mediaTitleView: TextView? = null
    private var mediaArtistView: TextView? = null
    private var mediaPlayPauseBtn: TextView? = null
    private var latestMediaState: MediaState = MediaState()

    // System telemetry refs (updated in place — no view recreation per tick)
    private var systemLine1: TextView? = null
    private var systemLine2: TextView? = null

    fun clearViews() {
        clockView = null
        weatherView = null
        dateView = null
        headerBatteryView = null
        mediaRoot = null
        mediaTitleView = null
        mediaArtistView = null
        mediaPlayPauseBtn = null
        systemLine1 = null
        systemLine2 = null
    }

    fun onMediaUpdated(state: MediaState) {
        latestMediaState = state
        updateMedia()
    }

    // -------------------------------------------------------------------------
    // BLOCK 1: HEADER
    // -------------------------------------------------------------------------
    fun buildHeader(): View {
        val ctx = ui.activity
        val landscape = isTwoColumnProvider()
        val widthDp = ctx.resources.configuration.screenWidthDp
        val narrow = widthDp <= 360
        val tablet = widthDp >= 720
        val chipSizeDp = when {
            narrow -> 44
            widthDp < 420 -> 42
            else -> 46
        }
        val chipGapDp = 6

        val root = LinearLayout(ctx).apply {
            orientation = if (narrow && !landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (narrow && !landscape) Gravity.START else Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(2), 0, ui.dp(10))
        }

        val left = LinearLayout(ctx).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (landscape) gravity = Gravity.CENTER_VERTICAL
            layoutParams = if (narrow && !landscape) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            } else {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = ui.dp(8)
                }
            }
        }

        val clockWeatherRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                if (narrow && !landscape) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        clockView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                tablet -> 44f
                landscape -> 34f
                narrow -> 36f
                else -> 38f
            }
            maxLines = 1
            setTextColor(ui.color(R.color.text_primary))
            includeFontPadding = false
            isFocusable = true
            contentDescription = "Открыть часы"
            setOnClickListener { openClockApp() }
        }

        weatherView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                tablet -> 16f
                narrow -> 14.5f
                else -> 15.5f
            }
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            minHeight = ui.dp(40)
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
            setTextColor(ui.color(R.color.text_secondary))
            background = ui.rowBg()
            isFocusable = true
            contentDescription = "Погода и прогноз"
            layoutParams = LinearLayout.LayoutParams(
                if (narrow && !landscape) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                if (narrow && !landscape) 1f else 0f
            ).apply {
                marginStart = ui.dp(8)
            }
            setOnClickListener { showWeatherDialog() }
        }

        val btnShade = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            text = "▾"
            contentDescription = "Быстрая шторка"
            gravity = Gravity.CENTER
            background = ui.chipBg()
            isFocusable = true
            setTextColor(ui.color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                ui.dp(if (narrow && !landscape) 40 else 42),
                ui.dp(if (narrow && !landscape) 40 else chipSizeDp)
            )
            ui.attachPressScale(this)
            setOnClickListener { onOpenShade() }
        }

        clockWeatherRow.addView(clockView)
        clockWeatherRow.addView(weatherView)
        if (narrow && !landscape) {
            clockWeatherRow.addView(btnShade)
        }

        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (landscape) {
                setPadding(ui.dp(14), 0, 0, 0)
            } else {
                setPadding(0, ui.dp(3), 0, 0)
            }
            setOnClickListener { openClockApp() }
        }

        val metaTextSize = when {
            tablet -> 14f
            narrow -> 12f
            else -> 12.5f
        }
        dateView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = metaTextSize
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_secondary))
        }

        headerBatteryView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = metaTextSize
            maxLines = 1
            setPadding(ui.dp(if (narrow) 8 else 10), 0, 0, 0)
            setTextColor(ui.color(R.color.text_secondary))
        }

        metaRow.addView(dateView)
        metaRow.addView(headerBatteryView)
        left.addView(clockWeatherRow)
        left.addView(metaRow)

        val btnDialer = ui.makeIconChipButton(R.drawable.ic_phone, "Телефон и контакты", chipSizeDp) {
            if (ui.prefs.isPackageBlocked(AppUpdater.PHONE_PACKAGE, appRepo.getOtherHomeLaunchers()) &&
                ui.prefs.isAppHidden(AppUpdater.PHONE_PACKAGE)
            ) {
                Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                return@makeIconChipButton
            }
            val phoneIntent = ctx.packageManager.getLaunchIntentForPackage(AppUpdater.PHONE_PACKAGE)
            if (phoneIntent != null) {
                phoneIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                AppRepository.attachSuiteExtras(phoneIntent, ui.prefs)
                try {
                    ctx.startActivity(phoneIntent)
                } catch (_: Exception) {
                    ctx.startActivity(Intent(ctx, DialerActivity::class.java))
                }
            } else {
                ctx.startActivity(Intent(ctx, DialerActivity::class.java))
            }
        }

        val btnSms = ui.makeIconChipButton(R.drawable.ic_sms, "Сообщения", chipSizeDp) {
            if (ui.prefs.isPackageBlocked(AppUpdater.SMS_PACKAGE, appRepo.getOtherHomeLaunchers())) {
                Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                return@makeIconChipButton
            }
            val smsIntent = ctx.packageManager.getLaunchIntentForPackage(AppUpdater.SMS_PACKAGE)
            if (smsIntent != null) {
                smsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                AppRepository.attachSuiteExtras(smsIntent, ui.prefs)
                try {
                    ctx.startActivity(smsIntent)
                } catch (_: Exception) {
                    openFallbackMessaging(ctx)
                }
            } else {
                openFallbackMessaging(ctx)
            }
        }

        val btnDrawer = ui.makeIconChipButton(R.drawable.ic_menu, "Все приложения", chipSizeDp) {
            onOpenDrawer()
        }

        val btnSettings = ui.makeIconChipButton(R.drawable.ic_settings, "Настройки", chipSizeDp) {
            com.neitl.launcher.ui.MasterPasswordDialog.requireAuth(
                activity = ctx,
                prefs = ui.prefs,
                title = "Настройки NEITL"
            ) {
                ctx.startActivity(
                    Intent(ctx, SettingsActivity::class.java).apply {
                        putExtra(SettingsActivity.EXTRA_MASTER_AUTH_OK, true)
                    }
                )
            }
        }

        val hasTelephony = ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
        val actionButtons = mutableListOf<View>()
        if (hasTelephony) {
            actionButtons.add(btnDialer)
            actionButtons.add(btnSms)
        }
        actionButtons.add(btnDrawer)
        actionButtons.add(btnSettings)

        root.addView(left)

        if (narrow && !landscape) {
            // Sleek terminal action bar on narrow screens (e.g. 384px mini-phone)
            // so clock, date, and battery never wrap or collide
            val actionsRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = ui.dp(8)
                }
            }
            actionButtons.forEachIndexed { idx, btn ->
                btn.layoutParams = LinearLayout.LayoutParams(0, ui.dp(chipSizeDp), 1f).apply {
                    if (idx < actionButtons.lastIndex) marginEnd = ui.dp(chipGapDp)
                }
                actionsRow.addView(btn)
            }
            root.addView(actionsRow)
        } else {
            val wideButtons = listOf<View>(btnShade) + actionButtons
            wideButtons.forEachIndexed { idx, btn ->
                if (idx > 0) {
                    (btn.layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(chipGapDp)
                }
                root.addView(btn)
            }
        }
        applyWeatherToView()
        return root
    }

    private fun openFallbackMessaging(ctx: android.content.Context) {
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_APP_MESSAGING)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun updateClockAndBattery(batteryIntent: Intent? = null) {
        val now = Date()
        clockView?.text = timeFmt.format(now)
        dateView?.text = dateFmt.format(now).lowercase(ruLocale)
        if (headerBatteryView == null) return

        val intent = if (batteryIntent?.action == Intent.ACTION_BATTERY_CHANGED) {
            batteryIntent
        } else {
            ui.activity.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } ?: return

        val isTv = ui.activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        val present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)
        if (isTv || !present) {
            headerBatteryView?.visibility = View.GONE
            return
        }
        headerBatteryView?.visibility = View.VISIBLE

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        applyBattery(pct, charging)
    }

    private fun applyBattery(percent: Int, isCharging: Boolean) {
        headerBatteryView?.apply {
            text = if (isCharging) "⚡${percent}%" else "${percent}%"
            setTextColor(
                when {
                    isCharging -> ui.color(R.color.accent_green)
                    percent <= 15 -> ui.color(R.color.accent_red)
                    else -> ui.color(R.color.text_secondary)
                }
            )
        }
    }

    // -------------------------------------------------------------------------
    // BLOCK 4: MEDIA
    // -------------------------------------------------------------------------
    fun buildMedia(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }
        mediaRoot = root

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.chipBg()
            setPadding(ui.dp(11), ui.dp(9), ui.dp(8), ui.dp(9))
        }

        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val mediaPkg = latestMediaState.packageName
                if (mediaPkg.isNotEmpty() && ui.prefs.isPackageBlocked(mediaPkg, appRepo.getOtherHomeLaunchers())) {
                    Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                } else {
                    mediaProvider.openPlayer()
                }
            }
            setOnLongClickListener {
                ui.onStartBlockDrag(root, BlockType.MEDIA)
                true
            }
        }

        mediaTitleView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_primary))
        }

        mediaArtistView = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_secondary))
        }

        info.addView(mediaTitleView)
        info.addView(mediaArtistView)

        val btnPrev = ui.makeInlineAction("|<", "Предыдущий трек") { mediaProvider.previous() }
        mediaPlayPauseBtn = ui.makeInlineAction("||", "Пауза или воспроизведение") { mediaProvider.playPause() }
        val btnNext = ui.makeInlineAction(">|", "Следующий трек") { mediaProvider.next() }

        row.addView(info)
        row.addView(btnPrev)
        row.addView(mediaPlayPauseBtn)
        row.addView(btnNext)

        root.addView(row)
        root.addView(ui.makeDivider().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(10)
        })
        return root
    }

    fun updateMedia() {
        val root = mediaRoot ?: return
        val s = latestMediaState
        if (!s.active) {
            root.visibility = View.GONE
            return
        }
        root.visibility = View.VISIBLE
        mediaTitleView?.text = "♪ ${s.title}"
        mediaArtistView?.text = s.artist.ifEmpty { s.packageName.substringAfterLast('.') }
        mediaPlayPauseBtn?.text = if (s.isPlaying) "||" else "▶"
    }

    // -------------------------------------------------------------------------
    // BLOCK 9: SYSTEM TELEMETRY (off-main-thread read, in-place TextView update)
    // -------------------------------------------------------------------------
    fun buildSystem(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(6))
        }
        val (hdr, hdrTitle) = ui.makeSectionHeaderPair(ctx.getString(R.string.section_system), null, null)
        root.addView(hdr)

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        systemLine1 = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(ui.color(R.color.text_secondary))
            setPadding(0, ui.dp(2), 0, ui.dp(2))
        }
        systemLine2 = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(ui.color(R.color.text_secondary))
            setPadding(0, ui.dp(2), 0, ui.dp(2))
        }
        body.addView(systemLine1)
        body.addView(systemLine2)
        root.addView(body)

        ui.bindCollapsibleDraggableHeader(hdrTitle, root, body, BlockType.SYSTEM) {
            ctx.getString(R.string.section_system)
        }
        return root
    }

    fun updateSystem() {
        if (systemLine1 == null || bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val s = systemProvider.readSnapshot()
                val l1 = String.format(
                    Locale.US,
                    "RAM   %.1f / %.1f GB   NET  %s",
                    s.ramUsedGb, s.ramTotalGb, s.networkLabel
                )
                val l2 = String.format(
                    Locale.US,
                    "DISK  %.1f GB FREE    BAT  %d%% (%.1f°C)",
                    s.storageFreeGb, s.batteryPercent, s.batteryTempC
                )
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    systemLine1?.text = l1
                    systemLine2?.text = l2
                    applyBattery(s.batteryPercent, s.isCharging)
                }
            }
        } catch (_: Exception) {
        }
    }

    fun updateWeather(forceRefresh: Boolean = false) {
        if (weatherView == null || bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val snapshot = WeatherProvider.fetchWeather(
                    prefs = ui.prefs,
                    userAgentVersion = BuildConfig.VERSION_NAME,
                    forceRefresh = forceRefresh
                )
                mainHandler.post {
                    if (ui.activity.isFinishing || ui.activity.isDestroyed) return@post
                    if (snapshot != null) {
                        latestWeather = snapshot
                    }
                    applyWeatherToView()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyWeatherToView() {
        val tv = weatherView ?: return
        val snap = latestWeather
        if (snap == null) {
            tv.text = "☁ --°"
            tv.setTextColor(ui.color(R.color.text_muted))
            return
        }
        val glyph = WeatherProvider.glyphForWmoCode(snap.weatherCode)
        val temp = WeatherProvider.formatTemp(snap.tempC)
        val tablet = ui.activity.resources.configuration.screenWidthDp >= 720
        tv.text = if (tablet) {
            val feels = WeatherProvider.formatTemp(snap.feelsLikeC)
            "$glyph $temp · ощущ. $feels · ${snap.city}"
        } else {
            "$glyph $temp"
        }
        tv.setTextColor(ui.color(R.color.text_primary))
    }

    private fun showWeatherDialog() {
        val ctx = ui.activity
        val snap = latestWeather
        val body = buildString {
            if (snap == null) {
                append("Город: ${ui.prefs.getWeatherCity()}\n")
                append("Данные погоды пока не загружены.\n")
                append("Проверьте подключение и нажмите «Обновить».")
            } else {
                val glyph = WeatherProvider.glyphForWmoCode(snap.weatherCode)
                val label = WeatherProvider.labelForWmoCode(snap.weatherCode)
                append("$glyph ${WeatherProvider.formatTemp(snap.tempC)}  $label\n")
                append("Ощущается: ${WeatherProvider.formatTemp(snap.feelsLikeC)}   Ветер: ${snap.windKmh} км/ч\n")
                if (snap.daily.isNotEmpty()) {
                    append("\nПРОГНОЗ НА 3 ДНЯ\n")
                    snap.daily.take(3).forEachIndexed { idx, day ->
                        val dayLabel = when (idx) {
                            0 -> "Сегодня"
                            1 -> "Завтра "
                            else -> day.dateIso.takeLast(5).replace("-", ".")
                        }
                        val dGlyph = WeatherProvider.glyphForWmoCode(day.weatherCode)
                        val minT = WeatherProvider.formatTemp(day.tempMinC)
                        val maxT = WeatherProvider.formatTemp(day.tempMaxC)
                        append("$dayLabel  $dGlyph  $minT .. $maxT  ${WeatherProvider.labelForWmoCode(day.weatherCode)}\n")
                    }
                }
            }
        }.trimEnd()

        val scroll = ScrollView(ctx).apply {
            setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(8))
        }
        val tv = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = body
            setTextColor(ui.color(R.color.text_primary))
        }
        scroll.addView(tv)

        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("Погода · ${snap?.city ?: ui.prefs.getWeatherCity()}")
            .setView(scroll)
            .setPositiveButton("Обновить") { _, _ ->
                Toast.makeText(ctx, "Обновление погоды...", Toast.LENGTH_SHORT).show()
                updateWeather(forceRefresh = true)
            }
            .setNeutralButton("Город") { _, _ ->
                showWeatherCityDialog()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showWeatherCityDialog() {
        val ctx = ui.activity
        val input = EditText(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            hint = "Например: Москва"
            setText(ui.prefs.getWeatherCity())
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setTextColor(ui.color(R.color.text_primary))
            setHintTextColor(ui.color(R.color.text_muted))
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        }

        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("Город погоды")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isEmpty() || bgExecutor.isShutdown) return@setPositiveButton
                Toast.makeText(ctx, "Поиск города...", Toast.LENGTH_SHORT).show()
                bgExecutor.execute {
                    val found = WeatherProvider.geocodeCity(query, BuildConfig.VERSION_NAME)
                    mainHandler.post {
                        if (ctx.isFinishing || ctx.isDestroyed) return@post
                        if (found != null) {
                            ui.prefs.setWeatherLocation(found.first, found.second, found.third)
                            Toast.makeText(ctx, "Город: ${found.first}", Toast.LENGTH_SHORT).show()
                            updateWeather(forceRefresh = true)
                        } else {
                            Toast.makeText(ctx, "Город не найден", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    fun openClockApp() {
        val ctx = ui.activity
        if (ui.prefs.isPackageBlocked(AppUpdater.CLOCK_PACKAGE, appRepo.getOtherHomeLaunchers())) {
            Toast.makeText(ctx, "Приложение ограничено", Toast.LENGTH_SHORT).show()
            return
        }
        val clockIntent = ctx.packageManager.getLaunchIntentForPackage(AppUpdater.CLOCK_PACKAGE)
        if (clockIntent != null) {
            clockIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            AppRepository.attachSuiteExtras(clockIntent, ui.prefs)
            try {
                ctx.startActivity(clockIntent)
                return
            } catch (_: Exception) {
            }
        }
        try {
            ctx.startActivity(
                Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
