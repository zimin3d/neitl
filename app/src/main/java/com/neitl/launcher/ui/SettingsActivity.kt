package com.neitl.launcher.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.neitl.launcher.BuildConfig
import com.neitl.launcher.R
import com.neitl.launcher.data.LockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.provider.WeatherProvider
import com.neitl.launcher.service.LockScreenService
import com.neitl.launcher.service.NeitlNotificationService
import com.neitl.launcher.update.AppUpdater
import com.neitl.launcher.update.ReleaseInfo
import com.neitl.launcher.update.SuiteApp
import com.neitl.launcher.update.SuiteAppStatus
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class SettingsActivity : Activity() {

    private enum class Tab(val label: String) {
        APPEARANCE("ВИД"),
        SCREEN("ЭКРАН"),
        SECURITY("ЗАЩИТА"),
        SYSTEM("СИСТЕМА")
    }

    private lateinit var prefs: Prefs
    private lateinit var outerLayout: LinearLayout
    private lateinit var bodyLayout: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var btnBack: TextView
    private lateinit var tabBar: LinearLayout
    private lateinit var dividerTop: View
    private lateinit var scrollView: ScrollView
    private lateinit var contentContainer: LinearLayout

    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)
    private var activeTab: Tab = Tab.APPEARANCE
    private var firstResume = true
    private var checkingAll = false
    private var downloadingAppId: String? = null
    private var pendingInstallApk: File? = null
    private var updateBannerText: String? = null
    private var updateBannerColor: Int = 0
    private val suiteStates = mutableMapOf<String, SuiteAppStatus>().apply {
        AppUpdater.SUITE_APPS.forEach { put(it.id, SuiteAppStatus.NotChecked) }
    }

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        prefs = Prefs(this)
        prefs.applyOrientation(this)
        outerLayout = findViewById(R.id.settingsOuter)
        bodyLayout = findViewById(R.id.settingsBody)
        headerTitle = findViewById(R.id.settingsHeaderTitle)
        btnBack = findViewById(R.id.btnBack)
        tabBar = findViewById(R.id.settingsTabBar)
        dividerTop = findViewById(R.id.dividerTop)
        scrollView = findViewById(R.id.settingsScroll)
        contentContainer = findViewById(R.id.settingsContent)

        if (savedInstanceState != null) {
            activeTab = Tab.entries.getOrElse(savedInstanceState.getInt(STATE_TAB, 0)) { Tab.APPEARANCE }
        }

        btnBack.isFocusable = true
        btnBack.setOnClickListener { finish() }
        ThemeManager.attachPressScale(btnBack)

        applyOuterPadding(0, 0, 0, 0)
        ViewCompat.setOnApplyWindowInsetsListener(outerLayout) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            applyOuterPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(outerLayout)

        if (prefs.hasMasterPassword() && !intent.getBooleanExtra(EXTRA_MASTER_AUTH_OK, false)) {
            outerLayout.visibility = View.INVISIBLE
            MasterPasswordDialog.requireAuth(
                activity = this,
                prefs = prefs,
                title = "Настройки NEITL",
                onCancelled = { finish() }
            ) {
                intent.putExtra(EXTRA_MASTER_AUTH_OK, true)
                outerLayout.visibility = View.VISIBLE
                applyThemeAndRender()
                tabBar.post {
                    if (!tabBar.isInTouchMode) {
                        tabBar.getChildAt(activeTab.ordinal)?.requestFocus()
                    }
                }
            }
        } else {
            applyThemeAndRender()
            tabBar.post {
                if (!tabBar.isInTouchMode) {
                    tabBar.getChildAt(activeTab.ordinal)?.requestFocus()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, activeTab.ordinal)
    }

    override fun onResume() {
        super.onResume()
        if (firstResume) {
            firstResume = false
        } else if (outerLayout.visibility == View.VISIBLE) {
            renderActiveTab()
        }
        val pending = pendingInstallApk
        if (pending != null && pending.exists() && packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = null
            AppUpdater.installApk(this, pending)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        bgExecutor.shutdownNow()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if ((requestCode == REQ_CALENDAR || requestCode == REQ_POST_NOTIF) &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            renderActiveTab()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT_SETTINGS -> {
                if (bgExecutor.isShutdown) return
                val json = prefs.exportSettingsJson()
                bgExecutor.execute {
                    val ok = try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                            out.flush()
                            true
                        } ?: false
                    } catch (_: Exception) {
                        false
                    }
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        Toast.makeText(
                            this,
                            if (ok) "Настройки сохранены в файл" else "Не удалось сохранить файл",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            REQ_IMPORT_SETTINGS -> {
                if (bgExecutor.isShutdown) return
                bgExecutor.execute {
                    val raw = try {
                        contentResolver.openInputStream(uri)?.use { input ->
                            val bytes = input.readBytes()
                            if (bytes.size > 512 * 1024) null else bytes.toString(Charsets.UTF_8)
                        }
                    } catch (_: Exception) {
                        null
                    }
                    val ok = raw != null && prefs.importSettingsJson(raw)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (ok) {
                            Toast.makeText(this, "Настройки успешно восстановлены", Toast.LENGTH_SHORT).show()
                            applyThemeAndRender()
                        } else {
                            Toast.makeText(this, "Неверный или повреждённый файл бэкапа", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    private fun isTwoPaneLandscape(): Boolean =
        resources.configuration.screenWidthDp >= 900

    private fun applyOuterPadding(barsLeft: Int, barsTop: Int, barsRight: Int, barsBottom: Int) {
        val widthDp = resources.configuration.screenWidthDp
        val hPadDp = when {
            widthDp >= 600 -> 28
            widthDp <= 340 -> 12
            else -> 14
        }
        outerLayout.setPadding(
            barsLeft + dp(hPadDp),
            barsTop + dp(12),
            barsRight + dp(hPadDp),
            barsBottom + dp(10)
        )
    }

    private fun applyThemeAndRender() {
        theme = ThemeManager.palette(prefs.getThemeId())
        ThemeManager.applySystemBars(this, theme)
        outerLayout.setBackgroundColor(theme.bg)
        scrollView.setBackgroundColor(theme.bg)
        headerTitle.setTextColor(theme.textSecondary)
        dividerTop.setBackgroundColor(theme.border)
        btnBack.background = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
        btnBack.setTextColor(theme.textPrimary)

        val twoPane = isTwoPaneLandscape()
        if (twoPane) {
            bodyLayout.orientation = LinearLayout.HORIZONTAL
            tabBar.orientation = LinearLayout.VERTICAL
            tabBar.layoutParams = LinearLayout.LayoutParams(
                dp(200),
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply {
                topMargin = dp(4)
                marginEnd = dp(16)
            }
            dividerTop.layoutParams = LinearLayout.LayoutParams(
                dp(1).coerceAtLeast(1),
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
                marginEnd = dp(20)
            }
            scrollView.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            )
            scrollView.setPadding(0, dp(4), 0, dp(24))
        } else {
            bodyLayout.orientation = LinearLayout.VERTICAL
            tabBar.orientation = LinearLayout.HORIZONTAL
            tabBar.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            dividerTop.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            )
            scrollView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            scrollView.setPadding(0, dp(12), 0, dp(24))
        }

        renderTabBar()
        renderActiveTab()
        ThemeManager.applyTypography(outerLayout, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun renderTabBar() {
        tabBar.removeAllViews()
        val density = resources.displayMetrics.density
        val compact = resources.configuration.screenWidthDp <= 340
        val twoPane = isTwoPaneLandscape()

        Tab.entries.forEachIndexed { idx, tab ->
            val selected = tab == activeTab
            val btn = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = when {
                    twoPane -> 12.5f
                    compact -> 10.5f
                    else -> 11.5f
                }
                text = if (selected) "[${tab.label}]" else tab.label
                maxLines = 1
                gravity = if (twoPane) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
                minHeight = dp(if (twoPane) 48 else 44)
                if (twoPane) setPadding(dp(14), dp(8), dp(14), dp(8))
                background = ThemeManager.chipDrawable(theme, density)
                isFocusable = true
                setTextColor(if (selected) theme.accent else theme.textSecondary)
                layoutParams = if (twoPane) {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(48)
                    ).apply {
                        if (idx < Tab.entries.lastIndex) bottomMargin = dp(8)
                    }
                } else {
                    LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                        if (idx < Tab.entries.lastIndex) marginEnd = dp(4)
                    }
                }
                ThemeManager.attachPressScale(this)
                setOnClickListener {
                    if (activeTab != tab) {
                        activeTab = tab
                        scrollView.scrollTo(0, 0)
                        renderTabBar()
                        renderActiveTab()
                        tabBar.getChildAt(tab.ordinal)?.requestFocus()
                    }
                }
            }
            tabBar.addView(btn)
        }
    }

    private fun renderActiveTab() {
        contentContainer.removeAllViews()
        when (activeTab) {
            Tab.APPEARANCE -> renderAppearanceTab()
            Tab.SCREEN -> renderScreenTab()
            Tab.SECURITY -> renderSecurityTab()
            Tab.SYSTEM -> renderSystemTab()
        }
        ThemeManager.applyTypography(outerLayout, prefs.getFontScale(), prefs.isBoldText())
    }

    // -------------------------------------------------------------------------
    // TAB 1: ВИД (Themes with 2-color preview dots + Icons)
    // -------------------------------------------------------------------------
    private fun renderAppearanceTab() {
        contentContainer.addView(makeSectionLabel("ТЕМА ОФОРМЛЕНИЯ"))
        val density = resources.displayMetrics.density
        val currentId = prefs.getThemeId()

        ThemeId.entries.forEach { id ->
            val pal = ThemeManager.palette(id)
            val selected = id == currentId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                background = ThemeManager.chipDrawable(theme, density)
                isFocusable = true
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
                ThemeManager.attachPressScale(this)
                setOnClickListener {
                    prefs.setThemeId(id)
                    applyThemeAndRender()
                    contentContainer.post {
                        if (!contentContainer.isInTouchMode) {
                            contentContainer.getChildAt(ThemeId.entries.indexOf(id) + 1)?.requestFocus()
                        }
                    }
                }
            }

            // 2-color palette preview dots (bg + accent)
            row.addView(makeColorDot(pal.bg, pal.border))
            row.addView(makeColorDot(pal.accent, pal.border, marginEndDp = 10))

            val label = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = id.label
                setTextColor(if (selected) theme.accent else theme.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val mark = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = if (selected) "[●]" else "[ ]"
                setTextColor(if (selected) theme.accent else theme.textMuted)
            }
            row.addView(label)
            row.addView(mark)
            contentContainer.addView(row)
        }

        contentContainer.addView(makeSectionLabel("ШРИФТ И ЧИТАЕМОСТЬ", topPadDp = 14))
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        val curScale = prefs.getFontScale()
        val fontScales = listOf(
            1.0f to "1.0x",
            1.15f to "1.15x",
            1.3f to "1.3x",
            1.5f to "1.5x"
        )
        fontScales.forEachIndexed { idx, (scaleVal, labelText) ->
            val selected = kotlin.math.abs(curScale - scaleVal) < 0.03f
            val btn = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = if (selected) "[$labelText]" else labelText
                gravity = Gravity.CENTER
                minHeight = dp(44)
                isFocusable = true
                background = ThemeManager.chipDrawable(theme, density)
                setTextColor(if (selected) theme.accent else theme.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (idx < fontScales.lastIndex) marginEnd = dp(6)
                }
                ThemeManager.attachPressScale(this)
                setOnClickListener {
                    prefs.setFontScale(scaleVal)
                    renderActiveTab()
                }
            }
            fontRow.addView(btn)
        }
        contentContainer.addView(fontRow)

        val boldEnabled = prefs.isBoldText()
        contentContainer.addView(
            makeChipAction(
                text = if (boldEnabled) "[ON]  Жирный шрифт" else "[OFF] Жирный шрифт",
                textColor = if (boldEnabled) theme.accent else theme.textMuted
            ) {
                prefs.setBoldText(!boldEnabled)
                renderActiveTab()
            }
        )

        contentContainer.addView(makeSectionLabel("ИНТЕРФЕЙС", topPadDp = 14))
        val showIcons = prefs.showIcons()
        contentContainer.addView(
            makeChipAction(
                text = if (showIcons) "[ON]  Ярлыки приложений" else "[OFF] Ярлыки приложений",
                textColor = if (showIcons) theme.accent else theme.textMuted
            ) {
                prefs.setShowIcons(!showIcons)
                renderActiveTab()
            }
        )

        contentContainer.addView(makeSectionLabel("ПОГОДА", topPadDp = 14))
        contentContainer.addView(
            makeChipAction(
                text = "[→] Город погоды: ${prefs.getWeatherCity()}",
                textColor = theme.textPrimary
            ) {
                showWeatherCityDialog()
            }
        )
    }

    private fun showWeatherCityDialog() {
        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            hint = "Например: Москва"
            setText(prefs.getWeatherCity())
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setTextColor(theme.textPrimary)
            setHintTextColor(theme.textMuted)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("Город погоды")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isEmpty() || bgExecutor.isShutdown) return@setPositiveButton
                Toast.makeText(this, "Поиск города...", Toast.LENGTH_SHORT).show()
                bgExecutor.execute {
                    val found = WeatherProvider.geocodeCity(query, BuildConfig.VERSION_NAME)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (found != null) {
                            prefs.setWeatherLocation(found.first, found.second, found.third)
                            Toast.makeText(this, "Город: ${found.first}", Toast.LENGTH_SHORT).show()
                            renderActiveTab()
                        } else {
                            Toast.makeText(this, "Город не найден", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun makeColorDot(fillColor: Int, strokeColor: Int, marginEndDp: Int = 5): View {
        val size = dp(13)
        return View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                setStroke(dp(1).coerceAtLeast(1), strokeColor)
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(marginEndDp)
            }
        }
    }

    // -------------------------------------------------------------------------
    // TAB 2: ЭКРАН (Short single-line block names, ON/OFF chip, 44dp ▲/▼)
    // -------------------------------------------------------------------------
    private fun renderScreenTab() {
        contentContainer.addView(makeSectionLabel("ПРЕСЕТЫ"))
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val btnTvPreset = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[ ТВ / Минимум ]"
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isFocusable = true
            background = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
            setTextColor(theme.accent)
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(6)
            }
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                val keep = setOf(
                    com.neitl.launcher.data.BlockType.HEADER,
                    com.neitl.launcher.data.BlockType.SEARCH,
                    com.neitl.launcher.data.BlockType.FAVORITES
                )
                com.neitl.launcher.data.BlockType.entries.forEach { b ->
                    prefs.setBlockEnabled(b, b in keep)
                }
                Toast.makeText(this@SettingsActivity, "Включён режим ТВ / Минимум", Toast.LENGTH_SHORT).show()
                renderActiveTab()
            }
        }
        val btnFullPreset = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[ Все блоки ]"
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isFocusable = true
            background = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
            setTextColor(theme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                com.neitl.launcher.data.BlockType.entries.forEach { b ->
                    prefs.setBlockEnabled(b, true)
                }
                Toast.makeText(this@SettingsActivity, "Все блоки включены", Toast.LENGTH_SHORT).show()
                renderActiveTab()
            }
        }
        presetRow.addView(btnTvPreset)
        presetRow.addView(btnFullPreset)
        contentContainer.addView(presetRow)

        contentContainer.addView(makeSectionLabel("ОРИЕНТАЦИЯ ЭКРАНА"))
        val orientRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val curOrient = prefs.getOrientationMode()
        val orientOptions = listOf(
            Prefs.ORIENTATION_AUTO to "Авто",
            Prefs.ORIENTATION_PORTRAIT to "Портрет",
            Prefs.ORIENTATION_LANDSCAPE to "Горизонт"
        )
        orientOptions.forEachIndexed { idx, (mode, label) ->
            val selected = curOrient == mode
            val btn = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = if (selected) "[$label]" else label
                gravity = Gravity.CENTER
                minHeight = dp(44)
                isFocusable = true
                background = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
                setTextColor(if (selected) theme.accent else theme.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (idx < orientOptions.lastIndex) marginEnd = dp(6)
                }
                ThemeManager.attachPressScale(this)
                setOnClickListener {
                    prefs.setOrientationMode(mode)
                    prefs.applyOrientation(this@SettingsActivity)
                    renderActiveTab()
                }
            }
            orientRow.addView(btn)
        }
        contentContainer.addView(orientRow)

        contentContainer.addView(makeSectionLabel("БЛОКИ И ПОРЯДОК"))
        val order = prefs.getBlockOrder().toMutableList()
        val density = resources.displayMetrics.density

        order.forEachIndexed { index, block ->
            val enabled = prefs.isBlockEnabled(block)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ThemeManager.chipDrawable(theme, density)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
                setPadding(dp(8), dp(4), dp(4), dp(4))
            }

            val toggleChip = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                text = if (enabled) "ON" else "OFF"
                gravity = Gravity.CENTER
                minWidth = dp(40)
                minHeight = dp(44)
                setTextColor(if (enabled) theme.accent else theme.textMuted)
                background = ThemeManager.rowRippleDrawable(theme)
                setOnClickListener {
                    prefs.setBlockEnabled(block, !enabled)
                    renderActiveTab()
                }
            }

            val labelTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = block.shortLabel
                setTextColor(if (enabled) theme.textPrimary else theme.textMuted)
                setPadding(dp(6), 0, dp(4), 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    prefs.setBlockEnabled(block, !enabled)
                    renderActiveTab()
                }
            }

            val vDiv = View(this).apply {
                setBackgroundColor(theme.border)
                layoutParams = LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(24)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(2)
                }
            }

            val canUp = index > 0
            val btnUp = makeOrderArrow("▲", "Вверх: ${block.shortLabel}", canUp) {
                val tmp = order[index - 1]
                order[index - 1] = order[index]
                order[index] = tmp
                prefs.setBlockOrder(order)
                renderActiveTab()
            }

            val canDown = index < order.lastIndex
            val btnDown = makeOrderArrow("▼", "Вниз: ${block.shortLabel}", canDown) {
                val tmp = order[index + 1]
                order[index + 1] = order[index]
                order[index] = tmp
                prefs.setBlockOrder(order)
                renderActiveTab()
            }

            row.addView(toggleChip)
            row.addView(labelTv)
            row.addView(vDiv)
            row.addView(btnUp)
            row.addView(btnDown)
            contentContainer.addView(row)
        }
    }

    private fun makeOrderArrow(symbol: String, desc: String, enabled: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = symbol
            contentDescription = desc
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(44)
            isEnabled = enabled
            isClickable = enabled
            if (enabled) background = ThemeManager.rowRippleDrawable(theme)
            setTextColor(if (enabled) theme.textSecondary else theme.border)
            if (enabled) setOnClickListener { onClick() }
        }
    }

    // -------------------------------------------------------------------------
    // TAB 3: ЗАЩИТА (Lock screen + live ●/○ permissions)
    // -------------------------------------------------------------------------
    private fun renderSecurityTab() {
        contentContainer.addView(makeSectionLabel("РОДИТЕЛЬСКИЙ КОНТРОЛЬ (МАСТЕР-ПАРОЛЬ)"))

        val hasMaster = prefs.hasMasterPassword()
        contentContainer.addView(
            makeChipAction(
                text = if (hasMaster) "[ON]  Мастер-пароль установлен (сменить)" else "[OFF] Задать мастер-пароль",
                textColor = if (hasMaster) theme.accent else theme.warn
            ) {
                if (hasMaster) {
                    MasterPasswordDialog.requireAuth(this, prefs, title = "Текущий мастер-пароль") {
                        MasterPasswordDialog.showSetPasswordDialog(this, prefs) { renderActiveTab() }
                    }
                } else {
                    MasterPasswordDialog.showSetPasswordDialog(this, prefs) { renderActiveTab() }
                }
            }
        )

        if (hasMaster) {
            contentContainer.addView(
                makeChipAction("[×] Отключить мастер-пароль", theme.danger) {
                    MasterPasswordDialog.requireAuth(this, prefs, title = "Подтвердите отключение") {
                        prefs.clearMasterPassword()
                        Toast.makeText(this, "Мастер-пароль отключён", Toast.LENGTH_SHORT).show()
                        renderActiveTab()
                    }
                }
            )
        }

        val blockSettings = prefs.isBlockSystemSettingsEnabled()
        contentContainer.addView(
            makeChipAction(
                text = if (blockSettings) "[ON]  Запретить «Настройки телефона»" else "[OFF] Запретить «Настройки телефона»",
                textColor = if (blockSettings) theme.accent else theme.textMuted
            ) {
                val next = !blockSettings
                prefs.setBlockSystemSettingsEnabled(next)
                if (next && !prefs.hasMasterPassword()) {
                    Toast.makeText(this, "Рекомендуем задать мастер-пароль, чтобы запрет нельзя было снять", Toast.LENGTH_LONG).show()
                }
                renderActiveTab()
            }
        )

        val whitelistOn = prefs.isWhitelistModeEnabled()
        contentContainer.addView(
            makeChipAction(
                text = if (whitelistOn) "[ON]  Режим «Только разрешённые» (белый список)" else "[OFF] Режим «Только разрешённые» (белый список)",
                textColor = if (whitelistOn) theme.accent else theme.textMuted
            ) {
                val next = !whitelistOn
                if (next && prefs.getAllowedApps().isEmpty()) {
                    showMultiAppsPicker(
                        title = "Выберите разрешённые приложения",
                        initialSelected = prefs.getAllowedApps()
                    ) { selected ->
                        if (selected.isEmpty()) {
                            Toast.makeText(this, "Выберите хотя бы одно приложение", Toast.LENGTH_SHORT).show()
                        } else {
                            prefs.setAllowedApps(selected)
                            prefs.setWhitelistModeEnabled(true)
                            Toast.makeText(this, "Белый список включён (${selected.size})", Toast.LENGTH_SHORT).show()
                            renderActiveTab()
                        }
                    }
                } else {
                    prefs.setWhitelistModeEnabled(next)
                    renderActiveTab()
                }
            }
        )

        val allowedCount = prefs.getAllowedApps().size
        contentContainer.addView(
            makeChipAction(
                text = "[→] Разрешённые приложения ($allowedCount)",
                textColor = if (whitelistOn) theme.accent else theme.textPrimary
            ) {
                showMultiAppsPicker(
                    title = "Разрешённые приложения",
                    initialSelected = prefs.getAllowedApps()
                ) { selected ->
                    prefs.setAllowedApps(selected)
                    Toast.makeText(this, "Разрешено приложений: ${selected.size}", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            }
        )

        val quietOn = prefs.isQuietHoursEnabled()
        val quietNow = prefs.isQuietHoursActiveNow()
        val quietPaused = quietOn && prefs.isQuietHoursPaused()
        val quietStateTag = when {
            quietPaused -> " • ПАУЗА ${prefs.getQuietHoursPauseRemainingMinutes()} мин"
            quietNow -> " • СЕЙЧАС"
            else -> ""
        }
        contentContainer.addView(
            makeChipAction(
                text = if (quietOn) "[ON]  «Тихий час» (${prefs.formatQuietHoursRange()}$quietStateTag)" else "[OFF] «Тихий час» (${prefs.formatQuietHoursRange()})",
                textColor = if (quietNow) theme.warn else if (quietOn) theme.accent else theme.textMuted
            ) {
                val next = !quietOn
                prefs.setQuietHoursEnabled(next)
                if (!next) {
                    prefs.clearQuietHoursPause()
                }
                if (next && prefs.getQuietHoursAllowedApps().isEmpty()) {
                    val defaults = buildSet {
                        add(AppUpdater.PHONE_PACKAGE)
                        add(AppUpdater.SMS_PACKAGE)
                        add(AppUpdater.CLOCK_PACKAGE)
                    }.filter { AppUpdater.getInstalledVersion(this, it) != null }.toSet()
                    if (defaults.isNotEmpty()) {
                        prefs.setQuietHoursAllowedApps(defaults)
                    }
                }
                renderActiveTab()
            }
        )

        if (quietNow) {
            contentContainer.addView(
                makeChipAction("[→] Пауза «Тихого часа» (15 / 30 / 60 мин)", theme.warn) {
                    MasterPasswordDialog.showQuietHoursPauseDialog(this, prefs) {
                        renderActiveTab()
                    }
                }
            )
        } else if (quietPaused) {
            contentContainer.addView(
                makeChipAction(
                    "[✕] Снять паузу «Тихого часа» (осталось ${prefs.getQuietHoursPauseRemainingMinutes()} мин)",
                    theme.accent
                ) {
                    prefs.clearQuietHoursPause()
                    renderActiveTab()
                }
            )
        }

        contentContainer.addView(
            makeChipAction(
                text = "[→] Время «Тихого часа»: ${prefs.formatQuietHoursRange()}",
                textColor = theme.textPrimary
            ) {
                showQuietHoursTimePicker()
            }
        )

        val quietAppsCount = prefs.getQuietHoursAllowedApps().size
        contentContainer.addView(
            makeChipAction(
                text = "[→] Приложения в «Тихий час» ($quietAppsCount)",
                textColor = if (quietOn) theme.accent else theme.textPrimary
            ) {
                showMultiAppsPicker(
                    title = "Приложения в «Тихий час»",
                    initialSelected = prefs.getQuietHoursAllowedApps()
                ) { selected ->
                    prefs.setQuietHoursAllowedApps(selected)
                    Toast.makeText(this, "Доступно в «Тихий час»: ${selected.size}", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            }
        )

        val hiddenCount = prefs.getHiddenApps().size
        contentContainer.addView(
            makeChipAction(
                text = "[→] Скрытые приложения ($hiddenCount)",
                textColor = if (hiddenCount > 0) theme.accent else theme.textPrimary
            ) {
                showMultiAppsPicker(
                    title = "Скрытые приложения",
                    initialSelected = prefs.getHiddenApps()
                ) { selected ->
                    prefs.setHiddenApps(selected)
                    Toast.makeText(this, "Скрыто приложений: ${selected.size}", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            }
        )

        contentContainer.addView(makeSectionLabel("ЭКРАН БЛОКИРОВКИ", topPadDp = 14))

        val lockEnabled = prefs.isLockScreenEnabled()
        contentContainer.addView(
            makeChipAction(
                text = if (lockEnabled) "[ON]  Экран блокировки NEITL" else "[OFF] Экран блокировки NEITL",
                textColor = if (lockEnabled) theme.accent else theme.textMuted
            ) {
                val next = !lockEnabled
                prefs.setLockScreenEnabled(next)
                LockScreenService.sync(this)
                if (next) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission()) {
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            REQ_POST_NOTIF
                        )
                    }
                    if (!Settings.canDrawOverlays(this)) {
                        Toast.makeText(
                            this,
                            "Для запуска на Android 10+ разрешите «Поверх других окон»",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                renderActiveTab()
            }
        )

        contentContainer.addView(
            makeChipAction("[→] Тип блокировки: ${prefs.getLockType().label}", theme.textPrimary) {
                showLockTypePicker()
            }
        )

        contentContainer.addView(
            makeChipAction("[→] Открыть превью блокировки", theme.textSecondary) {
                startActivity(Intent(this, LockScreenActivity::class.java))
            }
        )

        contentContainer.addView(makeSectionLabel("РАЗРЕШЕНИЯ", topPadDp = 14))

        val notifOk = NeitlNotificationService.isPermissionGranted(this)
        contentContainer.addView(
            makePermRow("Уведомления и медиа", notifOk) {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                }
            }
        )

        val calOk = CalendarProvider(this).hasReadPermission()
        contentContainer.addView(
            makePermRow("Календарь", calOk) {
                if (!calOk) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                        REQ_CALENDAR
                    )
                }
            }
        )

        val overlayOk = Settings.canDrawOverlays(this)
        contentContainer.addView(
            makePermRow("Поверх других окон", overlayOk) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                }
            }
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val postOk = hasPostNotificationsPermission()
            contentContainer.addView(
                makePermRow("Уведомления сервиса", postOk) {
                    if (!postOk) {
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            REQ_POST_NOTIF
                        )
                    }
                }
            )
        }
    }

    private fun makePermRow(title: String, granted: Boolean, onClick: () -> Unit): View {
        val glyph = if (granted) "●" else "○"
        val status = if (granted) "ВКЛ" else "ВЫКЛ"
        return makeChipAction(
            text = "$glyph $title: $status",
            textColor = if (granted) theme.accent else theme.textPrimary,
            onClick = onClick
        )
    }

    // -------------------------------------------------------------------------
    // TAB 4: СИСТЕМА (NEITL Suite Updater + Default Roles + Version)
    // -------------------------------------------------------------------------
    private fun renderSystemTab() {
        contentContainer.addView(makeSectionLabel("ОБНОВЛЕНИЯ NEITL"))

        val checkText = if (checkingAll) "[...] Проверка..." else "[ПРОВЕРИТЬ ВСЕ]"
        contentContainer.addView(
            makeChipAction(checkText, if (checkingAll) theme.textSecondary else theme.textPrimary) {
                checkAllSuiteUpdates()
            }
        )

        val density = resources.displayMetrics.density
        AppUpdater.SUITE_APPS.forEach { app ->
            val installedVer = if (app.packageName == packageName) {
                BuildConfig.VERSION_NAME
            } else {
                AppUpdater.getInstalledVersion(this, app.packageName)
            }
            val state = suiteStates[app.id] ?: SuiteAppStatus.NotChecked

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ThemeManager.inputDrawable(theme, density)
                setPadding(dp(11), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val nameTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = app.displayName
                setTextColor(theme.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val verTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = if (installedVer != null) "v$installedVer" else "не установлено"
                setTextColor(if (installedVer != null) theme.textSecondary else theme.textMuted)
            }
            topRow.addView(nameTv)
            topRow.addView(verTv)
            card.addView(topRow)

            val bottomRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
            }

            val (statusText, statusColor, actionLabel, actionRelease) = when (state) {
                is SuiteAppStatus.NotChecked -> Quad("не проверено", theme.textMuted, null, null)
                is SuiteAppStatus.Checking -> Quad("проверка...", theme.textSecondary, null, null)
                is SuiteAppStatus.NotInstalled -> Quad(
                    "доступна ${state.release.tagName}",
                    theme.accent,
                    "[УСТАНОВИТЬ]",
                    state.release
                )
                is SuiteAppStatus.UpdateAvailable -> Quad(
                    "обновление ${state.release.tagName}",
                    theme.accent,
                    "[ОБНОВИТЬ]",
                    state.release
                )
                is SuiteAppStatus.UpToDate -> {
                    val v = state.latestVersion?.let { "v$it" } ?: "v${state.installedVersion}"
                    Quad("актуальная ($v)", theme.accent, null, null)
                }
                is SuiteAppStatus.NoReleaseYet -> Quad("релизов пока нет", theme.textMuted, null, null)
                is SuiteAppStatus.Downloading -> Quad(
                    if (state.percent >= 0) "загрузка: ${state.percent}%" else "загрузка...",
                    theme.accent,
                    null,
                    null
                )
                is SuiteAppStatus.Error -> Quad("ошибка: ${state.message}", theme.danger, null, null)
            }

            val statusTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = statusText
                setTextColor(statusColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            bottomRow.addView(statusTv)

            if (actionLabel != null && actionRelease != null && downloadingAppId == null) {
                val actionBtn = TextView(this).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11.5f
                    text = actionLabel
                    gravity = Gravity.CENTER
                    minHeight = dp(44)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = ThemeManager.chipDrawable(theme, density)
                    setTextColor(theme.accent)
                    ThemeManager.attachPressScale(this)
                    setOnClickListener { showSuiteInstallDialog(app, installedVer, actionRelease) }
                }
                bottomRow.addView(actionBtn)
            }

            card.addView(bottomRow)
            contentContainer.addView(card)
        }

        if (!updateBannerText.isNullOrEmpty()) {
            val banner = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = updateBannerText
                setTextColor(if (updateBannerColor != 0) updateBannerColor else theme.textMuted)
                setPadding(0, dp(4), 0, dp(4))
            }
            contentContainer.addView(banner)
        }

        contentContainer.addView(makeSectionLabel("РЕЗЕРВНАЯ КОПИЯ НАСТРОЕК", topPadDp = 14))
        contentContainer.addView(
            makeChipAction("[→] Экспорт настроек в файл (JSON)", theme.textPrimary) {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "neitl-settings.json")
                }
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_EXPORT_SETTINGS)
                } catch (_: Exception) {
                    Toast.makeText(this, "Не удалось открыть файловый менеджер", Toast.LENGTH_SHORT).show()
                }
            }
        )
        contentContainer.addView(
            makeChipAction("[→] Импорт настроек из файла (JSON)", theme.textPrimary) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
                }
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_IMPORT_SETTINGS)
                } catch (_: Exception) {
                    Toast.makeText(this, "Не удалось открыть файловый менеджер", Toast.LENGTH_SHORT).show()
                }
            }
        )

        contentContainer.addView(makeSectionLabel("ПРИЛОЖЕНИЯ ПО УМОЛЧАНИЮ", topPadDp = 14))
        contentContainer.addView(
            makeChipAction("[→] Лаунчер по умолчанию", theme.textPrimary) {
                try {
                    startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        )
        contentContainer.addView(
            makeChipAction("[→] Телефон и SMS по умолчанию", theme.textPrimary) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        )

        val versionFooter = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            text = "NEITL Launcher v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"
            setTextColor(theme.textMuted)
            setPadding(0, dp(12), 0, dp(4))
        }
        contentContainer.addView(versionFooter)
    }

    private data class Quad(
        val text: String,
        val color: Int,
        val actionLabel: String?,
        val release: ReleaseInfo?
    )

    private fun checkAllSuiteUpdates() {
        if (checkingAll || downloadingAppId != null || bgExecutor.isShutdown) return
        checkingAll = true
        updateBannerText = null
        AppUpdater.SUITE_APPS.forEach { suiteStates[it.id] = SuiteAppStatus.Checking }
        renderActiveTab()

        val uaVersion = BuildConfig.VERSION_NAME
        val installedById = AppUpdater.SUITE_APPS.associate { app ->
            val v = if (app.packageName == packageName) uaVersion
            else AppUpdater.getInstalledVersion(this, app.packageName)
            app.id to v
        }

        bgExecutor.execute {
            AppUpdater.SUITE_APPS.forEach { app ->
                val st = AppUpdater.checkSuiteApp(app, installedById[app.id], uaVersion)
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    suiteStates[app.id] = st
                    if (activeTab == Tab.SYSTEM) renderActiveTab()
                }
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                checkingAll = false
                if (activeTab == Tab.SYSTEM) renderActiveTab()
            }
        }
    }

    private fun showSuiteInstallDialog(app: SuiteApp, installedVer: String?, release: ReleaseInfo) {
        val sizeMb = if (release.sizeBytes > 0L) {
            String.format(Locale.US, "%.2f МБ", release.sizeBytes / (1024.0 * 1024.0))
        } else {
            ""
        }
        val notesBody = release.notes.ifBlank { "Нет описания изменений." }
        val message = buildString {
            append("Приложение: ${app.displayName}\n")
            append("Установлено: ${if (installedVer != null) "v$installedVer" else "не установлено"}\n")
            append("Релиз: ${release.tagName}")
            if (sizeMb.isNotEmpty()) append(" ($sizeMb)")
            append("\n\n")
            append(notesBody)
        }

        val scroll = ScrollView(this).apply {
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = message
            setTextColor(theme.textPrimary)
        }
        scroll.addView(tv)

        val actionWord = if (installedVer == null) "Установить" else "Обновить"
        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("${app.displayName} ${release.tagName}")
            .setView(scroll)
            .setPositiveButton(actionWord) { _, _ ->
                downloadAndInstallSuiteApp(app, release)
            }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun downloadAndInstallSuiteApp(app: SuiteApp, release: ReleaseInfo) {
        if (downloadingAppId != null || bgExecutor.isShutdown) return
        downloadingAppId = app.id
        suiteStates[app.id] = SuiteAppStatus.Downloading(0)
        updateBannerText = "Загрузка ${release.apkName}..."
        updateBannerColor = theme.textSecondary
        renderActiveTab()

        val uaVersion = BuildConfig.VERSION_NAME
        bgExecutor.execute {
            try {
                val apkFile = AppUpdater.downloadApk(
                    context = applicationContext,
                    release = release,
                    currentVersion = uaVersion,
                    appPrefix = app.id,
                    expectedPackageName = app.packageName
                ) { pct ->
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        suiteStates[app.id] = SuiteAppStatus.Downloading(pct)
                        if (activeTab == Tab.SYSTEM) renderActiveTab()
                    }
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    downloadingAppId = null
                    val installedVer = if (app.packageName == packageName) uaVersion
                    else AppUpdater.getInstalledVersion(this, app.packageName)
                    suiteStates[app.id] = AppUpdater.resolveSuiteStatus(installedVer, release)

                    val started = AppUpdater.installApk(this, apkFile)
                    if (started) {
                        updateBannerText = "Запущен установщик ${app.displayName} ${release.tagName}"
                        updateBannerColor = theme.accent
                    } else {
                        pendingInstallApk = apkFile
                        updateBannerText = "Разрешите установку из этого источника — установка продолжится автоматически"
                        updateBannerColor = theme.warn
                    }
                    if (activeTab == Tab.SYSTEM) renderActiveTab()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    downloadingAppId = null
                    suiteStates[app.id] = SuiteAppStatus.Error(e.message ?: "ошибка загрузки")
                    updateBannerText = "Ошибка загрузки ${app.displayName}: ${e.message ?: "неизвестная ошибка"}"
                    updateBannerColor = theme.danger
                    if (activeTab == Tab.SYSTEM) renderActiveTab()
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // LOCK SECRET DIALOGS
    // -------------------------------------------------------------------------
    private fun showLockTypePicker() {
        val types = LockType.entries
        val labels = types.map { it.label }.toTypedArray()
        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("Тип блокировки экрана")
            .setItems(labels) { _, which ->
                when (types[which]) {
                    LockType.SWIPE -> {
                        prefs.setLockType(LockType.SWIPE)
                        renderActiveTab()
                    }
                    LockType.PIN -> showTextSecretSetupDialog(LockType.PIN)
                    LockType.PASSWORD -> showTextSecretSetupDialog(LockType.PASSWORD)
                    LockType.PATTERN -> showPatternSetupDialog()
                }
            }
            .show()
    }

    private fun saveSecretAsync(type: LockType, secret: String, pinLength: Int? = null, onSaved: () -> Unit = {}) {
        if (bgExecutor.isShutdown) return
        bgExecutor.execute {
            prefs.setLockSecret(secret, pinLength = pinLength)
            prefs.setLockType(type)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                renderActiveTab()
                Toast.makeText(this, "${type.label} сохранён", Toast.LENGTH_SHORT).show()
                onSaved()
            }
        }
    }

    private fun showTextSecretSetupDialog(type: LockType) {
        val isPin = type == LockType.PIN
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val inputType = if (isPin) {
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val first = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            hint = if (isPin) "Введите PIN (4–8 цифр)" else "Введите пароль (от 4 символов)"
            this.inputType = inputType
        }
        val confirm = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            hint = "Повторите"
            this.inputType = inputType
        }
        box.addView(first)
        box.addView(confirm)

        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("Настройка: ${type.label}")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val a = first.text?.toString().orEmpty()
                val b = confirm.text?.toString().orEmpty()
                if (a.length < 4) {
                    Toast.makeText(this, "Минимум 4 символа", Toast.LENGTH_SHORT).show()
                } else if (isPin && a.length > 8) {
                    Toast.makeText(this, "Максимум 8 цифр", Toast.LENGTH_SHORT).show()
                } else if (a != b) {
                    Toast.makeText(this, "Значения не совпадают", Toast.LENGTH_SHORT).show()
                } else {
                    saveSecretAsync(type, a, pinLength = if (isPin) a.length else null)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showPatternSetupDialog() {
        var firstPattern: String? = null
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "Нарисуйте ключ (минимум 4 точки)"
            setTextColor(theme.textSecondary)
            setPadding(0, 0, 0, dp(10))
        }
        val patternView = PatternLockView(this).apply { applyTheme(theme) }
        box.addView(status)
        box.addView(patternView)

        val dialog = AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("Графический ключ")
            .setView(box)
            .setNegativeButton("Отмена", null)
            .create()

        patternView.onPatternComplete = { seq ->
            val dotCount = seq.split("-").size
            if (dotCount < 4) {
                status.text = "Соедините минимум 4 точки"
                status.setTextColor(theme.danger)
                patternView.showError()
            } else if (firstPattern == null) {
                firstPattern = seq
                status.text = "Повторите ключ для подтверждения"
                status.setTextColor(theme.accent)
                patternView.clear()
            } else if (firstPattern == seq) {
                status.text = "Сохранение..."
                status.setTextColor(theme.textSecondary)
                saveSecretAsync(LockType.PATTERN, seq) { dialog.dismiss() }
            } else {
                firstPattern = null
                status.text = "Не совпало — нарисуйте заново"
                status.setTextColor(theme.danger)
                patternView.showError()
            }
        }
        dialog.show()
    }

    // -------------------------------------------------------------------------
    // HELPERS
    // -------------------------------------------------------------------------
    private fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun makeSectionLabel(text: String, topPadDp: Int = 2): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            this.text = text
            setTextColor(theme.textSecondary)
            setPadding(0, dp(topPadDp), 0, dp(8))
        }
    }

    private fun makeChipAction(text: String, textColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            this.text = text
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(46)
            background = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
            setTextColor(textColor)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            ThemeManager.attachPressScale(this)
            setOnClickListener { onClick() }
        }
    }

    private fun showQuietHoursTimePicker() {
        val hours = Array(24) { String.format("%02d:00", it) }
        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("Начало «Тихого часа»")
            .setSingleChoiceItems(hours, prefs.getQuietHoursStart()) { startDlg, startHour ->
                startDlg.dismiss()
                AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
                    .setTitle("Конец «Тихого часа» (начало ${hours[startHour]})")
                    .setSingleChoiceItems(hours, prefs.getQuietHoursEnd()) { endDlg, endHour ->
                        endDlg.dismiss()
                        prefs.setQuietHoursStart(startHour)
                        prefs.setQuietHoursEnd(endHour)
                        Toast.makeText(
                            this,
                            "Тихий час: ${prefs.formatQuietHoursRange()}",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderActiveTab()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showMultiAppsPicker(
        title: String,
        initialSelected: Set<String>,
        onSaved: (Set<String>) -> Unit
    ) {
        if (bgExecutor.isShutdown) return
        Toast.makeText(this, "Загрузка списка приложений...", Toast.LENGTH_SHORT).show()
        bgExecutor.execute {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val leanbackIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(launcherIntent, 0) +
                pm.queryIntentActivities(leanbackIntent, 0)
            val seen = HashSet<String>()
            val apps = ArrayList<Pair<String, String>>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == packageName || !seen.add(pkg)) continue
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
                apps.add(pkg to label)
            }
            apps.sortBy { it.second.lowercase(Locale.getDefault()) }

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (apps.isEmpty()) {
                    Toast.makeText(this, "Приложения не найдены", Toast.LENGTH_SHORT).show()
                    return@post
                }
                val selected = initialSelected.toMutableSet()
                val labels = apps.map { it.second }.toTypedArray()
                val checked = apps.map { it.first in selected }.toBooleanArray()

                AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
                    .setTitle(title)
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                        val pkg = apps[which].first
                        if (isChecked) selected.add(pkg) else selected.remove(pkg)
                    }
                    .setPositiveButton("Сохранить") { _, _ ->
                        onSaved(selected)
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_MASTER_AUTH_OK = "master_auth_ok"
        private const val REQ_CALENDAR = 101
        private const val REQ_POST_NOTIF = 105
        private const val REQ_EXPORT_SETTINGS = 107
        private const val REQ_IMPORT_SETTINGS = 108
        private const val STATE_TAB = "settings_active_tab"
    }
}
