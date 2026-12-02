package com.neitl.launcher.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.neitl.launcher.BuildConfig
import com.neitl.launcher.R
import com.neitl.launcher.data.LockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.service.LockScreenService
import com.neitl.launcher.service.NeitlNotificationService
import com.neitl.launcher.update.AppUpdater
import com.neitl.launcher.update.ReleaseInfo
import com.neitl.launcher.update.SuiteApp
import com.neitl.launcher.update.SuiteAppStatus
import java.io.File
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var blocksContainer: LinearLayout
    private lateinit var btnTheme: TextView
    private lateinit var btnToggleIcons: TextView
    private lateinit var btnToggleLockScreen: TextView
    private lateinit var btnLockType: TextView
    private lateinit var btnNotifPerm: TextView
    private lateinit var btnCalPerm: TextView
    private lateinit var btnOverlayPerm: TextView
    private lateinit var btnPostNotifPerm: TextView
    private lateinit var btnCheckUpdate: TextView
    private lateinit var suiteAppsContainer: LinearLayout
    private lateinit var txtUpdateStatus: TextView
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)
    private var checkingAll = false
    private var downloadingAppId: String? = null
    private var pendingInstallApk: File? = null
    private val suiteStates = mutableMapOf<String, SuiteAppStatus>().apply {
        AppUpdater.SUITE_APPS.forEach { put(it.id, SuiteAppStatus.NotChecked) }
    }

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        prefs = Prefs(this)
        blocksContainer = findViewById(R.id.blocksContainer)
        btnTheme = findViewById(R.id.btnTheme)
        btnToggleIcons = findViewById(R.id.btnToggleIcons)
        btnToggleLockScreen = findViewById(R.id.btnToggleLockScreen)
        btnLockType = findViewById(R.id.btnLockType)
        btnNotifPerm = findViewById(R.id.btnNotifPerm)
        btnCalPerm = findViewById(R.id.btnCalPerm)
        btnOverlayPerm = findViewById(R.id.btnOverlayPerm)
        btnPostNotifPerm = findViewById(R.id.btnPostNotifPerm)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)
        suiteAppsContainer = findViewById(R.id.suiteAppsContainer)
        txtUpdateStatus = findViewById(R.id.txtUpdateStatus)

        btnTheme.setOnClickListener { showThemePicker() }

        btnToggleIcons.setOnClickListener {
            prefs.setShowIcons(!prefs.showIcons())
            updateIconsToggleLabel()
        }

        btnToggleLockScreen.setOnClickListener {
            val enable = !prefs.isLockScreenEnabled()
            prefs.setLockScreenEnabled(enable)
            LockScreenService.sync(this)
            updateLockScreenToggleLabel()
            if (enable) {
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
                        "Для запуска поверх экрана на Android 10+ разрешите «Поверх других окон»",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        btnLockType.setOnClickListener { showLockTypePicker() }

        findViewById<TextView>(R.id.btnPreviewLockScreen).setOnClickListener {
            startActivity(Intent(this, LockScreenActivity::class.java))
        }

        val scroll = findViewById<ScrollView>(R.id.settingsScroll)
        val root = findViewById<LinearLayout>(R.id.settingsRoot)
        val widthDp = resources.configuration.screenWidthDp
        if (widthDp >= 600) {
            val dp = resources.displayMetrics.density
            val hPad = (((widthDp - 560) / 2).coerceAtLeast(24) * dp).toInt()
            root.setPadding(hPad, (18 * dp).toInt(), hPad, (32 * dp).toInt())
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<TextView>(R.id.btnDefaultHome).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        btnNotifPerm.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
            }
        }

        btnCalPerm.setOnClickListener {
            if (CalendarProvider(this).hasPermission()) return@setOnClickListener
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_CALENDAR),
                REQ_CALENDAR
            )
        }

        btnOverlayPerm.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            btnPostNotifPerm.visibility = View.VISIBLE
            btnPostNotifPerm.setOnClickListener {
                if (!hasPostNotificationsPermission()) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        REQ_POST_NOTIF
                    )
                }
            }
        }

        btnCheckUpdate.setOnClickListener { checkAllSuiteUpdates() }
        ThemeManager.attachPressScale(btnCheckUpdate)

        applyThemeToScreen()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionLabels()
        renderSuiteApps()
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
            updatePermissionLabels()
        }
    }

    private fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun applyThemeToScreen() {
        theme = ThemeManager.palette(prefs.getThemeId())
        ThemeManager.applySystemBars(this, theme)
        val density = resources.displayMetrics.density

        findViewById<ScrollView>(R.id.settingsScroll).setBackgroundColor(theme.bg)
        findViewById<LinearLayout>(R.id.settingsRoot).setBackgroundColor(theme.bg)

        findViewById<TextView>(R.id.settingsHeaderTitle).setTextColor(theme.textSecondary)
        findViewById<TextView>(R.id.labelBlocksSection).setTextColor(theme.textSecondary)
        findViewById<TextView>(R.id.labelSystemSection).setTextColor(theme.textSecondary)
        findViewById<TextView>(R.id.labelUpdatesSection).setTextColor(theme.textSecondary)
        findViewById<View>(R.id.dividerTop).setBackgroundColor(theme.border)
        findViewById<View>(R.id.dividerBottom).setBackgroundColor(theme.border)
        findViewById<View>(R.id.dividerUpdates).setBackgroundColor(theme.border)
        txtUpdateStatus.setTextColor(theme.textMuted)

        val chipButtons = listOf(
            findViewById<TextView>(R.id.btnBack),
            btnTheme,
            btnToggleIcons,
            btnToggleLockScreen,
            btnLockType,
            findViewById<TextView>(R.id.btnPreviewLockScreen),
            findViewById<TextView>(R.id.btnDefaultHome),
            btnNotifPerm,
            btnCalPerm,
            btnOverlayPerm,
            btnPostNotifPerm,
            btnCheckUpdate
        )
        chipButtons.forEach { btn ->
            btn.background = ThemeManager.chipDrawable(theme, density)
            btn.setTextColor(theme.textPrimary)
        }
        findViewById<TextView>(R.id.btnPreviewLockScreen).setTextColor(theme.textSecondary)

        if (!checkingAll) {
            btnCheckUpdate.text = "[ПРОВЕРИТЬ ВСЕ]"
        }

        btnTheme.text = "[→] Тема оформления: ${theme.id.label}"
        updateIconsToggleLabel()
        updateLockScreenToggleLabel()
        updateLockTypeLabel()
        updatePermissionLabels()
        renderBlocks()
        renderSuiteApps()
    }

    private fun showThemePicker() {
        val themes = ThemeId.entries
        val labels = themes.map { it.label }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Тема оформления")
            .setItems(labels) { _, which ->
                prefs.setThemeId(themes[which])
                applyThemeToScreen()
            }
            .show()
    }

    private fun updateIconsToggleLabel() {
        val show = prefs.showIcons()
        btnToggleIcons.text = if (show) "[x] Показывать ярлыки приложений" else "[ ] Показывать ярлыки приложений"
        btnToggleIcons.setTextColor(if (show) theme.textPrimary else theme.textMuted)
    }

    private fun updateLockScreenToggleLabel() {
        val enabled = prefs.isLockScreenEnabled()
        btnToggleLockScreen.text = if (enabled) {
            "[x] Минималистичный экран блокировки"
        } else {
            "[ ] Минималистичный экран блокировки"
        }
        btnToggleLockScreen.setTextColor(if (enabled) theme.accent else theme.textMuted)
    }

    private fun updateLockTypeLabel() {
        btnLockType.text = "[→] Тип блокировки: ${prefs.getLockType().label}"
    }

    private fun showLockTypePicker() {
        val types = LockType.entries
        val labels = types.map { it.label }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Тип блокировки экрана")
            .setItems(labels) { _, which ->
                when (types[which]) {
                    LockType.SWIPE -> {
                        prefs.setLockType(LockType.SWIPE)
                        updateLockTypeLabel()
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
                updateLockTypeLabel()
                Toast.makeText(this, "${type.label} сохранён", Toast.LENGTH_SHORT).show()
                onSaved()
            }
        }
    }

    private fun showTextSecretSetupDialog(type: LockType) {
        val isPin = type == LockType.PIN
        val dp = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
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

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
        val dp = resources.displayMetrics.density
        var firstPattern: String? = null

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
        }
        val status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "Нарисуйте ключ (минимум 4 точки)"
            setTextColor(theme.textSecondary)
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        val patternView = PatternLockView(this).apply {
            applyTheme(theme)
        }
        box.addView(status)
        box.addView(patternView)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
                saveSecretAsync(LockType.PATTERN, seq) {
                    dialog.dismiss()
                }
            } else {
                firstPattern = null
                status.text = "Не совпало — нарисуйте заново"
                status.setTextColor(theme.danger)
                patternView.showError()
            }
        }

        dialog.show()
    }

    private fun updatePermissionLabels() {
        val notifOk = NeitlNotificationService.isPermissionGranted(this)
        btnNotifPerm.text = "[→] Уведомления и медиа: ${if (notifOk) "ВКЛ" else "ВЫКЛ"}"
        btnNotifPerm.setTextColor(if (notifOk) theme.accent else theme.textPrimary)

        val calOk = CalendarProvider(this).hasPermission()
        btnCalPerm.text = "[→] Календарь: ${if (calOk) "ВКЛ" else "ВЫКЛ"}"
        btnCalPerm.setTextColor(if (calOk) theme.accent else theme.textPrimary)

        val overlayOk = Settings.canDrawOverlays(this)
        btnOverlayPerm.text = "[→] Поверх других окон: ${if (overlayOk) "ВКЛ" else "ВЫКЛ"}"
        btnOverlayPerm.setTextColor(if (overlayOk) theme.accent else theme.textPrimary)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val postOk = hasPostNotificationsPermission()
            btnPostNotifPerm.text = "[→] Показ уведомлений сервиса: ${if (postOk) "ВКЛ" else "ВЫКЛ"}"
            btnPostNotifPerm.setTextColor(if (postOk) theme.accent else theme.textPrimary)
        }
    }

    private fun renderBlocks() {
        blocksContainer.removeAllViews()
        val order = prefs.getBlockOrder().toMutableList()
        val dp = resources.displayMetrics.density

        order.forEachIndexed { index, block ->
            val enabled = prefs.isBlockEnabled(block)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ThemeManager.chipDrawable(theme, dp)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = (6 * dp).toInt()
                layoutParams = lp
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (8 * dp).toInt(), (9 * dp).toInt())
            }

            val toggleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (44 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    prefs.setBlockEnabled(block, !enabled)
                    renderBlocks()
                }
            }

            val checkCol = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = if (enabled) "[x]" else "[ ]"
                setTextColor(if (enabled) theme.accent else theme.textMuted)
                layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            val labelCol = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = block.label
                setTextColor(if (enabled) theme.textPrimary else theme.textMuted)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            toggleRow.addView(checkCol)
            toggleRow.addView(labelCol)

            val vDiv = View(this).apply {
                setBackgroundColor(theme.border)
                layoutParams = LinearLayout.LayoutParams((1 * dp).toInt().coerceAtLeast(1), (24 * dp).toInt()).apply {
                    marginStart = (8 * dp).toInt()
                    marginEnd = (4 * dp).toInt()
                }
            }

            val canUp = index > 0
            val btnUp = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = "▲"
                contentDescription = "Переместить ${block.label} вверх"
                gravity = Gravity.CENTER
                minWidth = (44 * dp).toInt()
                minHeight = (44 * dp).toInt()
                isEnabled = canUp
                isClickable = canUp
                if (canUp) background = ThemeManager.rowRippleDrawable(theme)
                setTextColor(if (canUp) theme.textSecondary else theme.border)
                if (canUp) {
                    setOnClickListener {
                        val tmp = order[index - 1]
                        order[index - 1] = order[index]
                        order[index] = tmp
                        prefs.setBlockOrder(order)
                        renderBlocks()
                    }
                }
            }

            val canDown = index < order.lastIndex
            val btnDown = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = "▼"
                contentDescription = "Переместить ${block.label} вниз"
                gravity = Gravity.CENTER
                minWidth = (44 * dp).toInt()
                minHeight = (44 * dp).toInt()
                isEnabled = canDown
                isClickable = canDown
                if (canDown) background = ThemeManager.rowRippleDrawable(theme)
                setTextColor(if (canDown) theme.textSecondary else theme.border)
                if (canDown) {
                    setOnClickListener {
                        val tmp = order[index + 1]
                        order[index + 1] = order[index]
                        order[index] = tmp
                        prefs.setBlockOrder(order)
                        renderBlocks()
                    }
                }
            }

            row.addView(toggleRow)
            row.addView(vDiv)
            row.addView(btnUp)
            row.addView(btnDown)
            blocksContainer.addView(row)
        }
    }

    private fun renderSuiteApps() {
        suiteAppsContainer.removeAllViews()
        val dp = resources.displayMetrics.density

        AppUpdater.SUITE_APPS.forEach { app ->
            val installedVer = if (app.packageName == packageName) {
                BuildConfig.VERSION_NAME
            } else {
                AppUpdater.getInstalledVersion(this, app.packageName)
            }
            val state = suiteStates[app.id] ?: SuiteAppStatus.NotChecked

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ThemeManager.inputDrawable(theme, dp)
                setPadding((11 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6 * dp).toInt()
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
                setPadding(0, (4 * dp).toInt(), 0, 0)
            }

            val (statusText, statusColor, actionLabel, actionRelease) = when (state) {
                is SuiteAppStatus.NotChecked -> Quad("нажмите [ПРОВЕРИТЬ ВСЕ]", theme.textMuted, null, null)
                is SuiteAppStatus.Checking -> Quad("проверка...", theme.textSecondary, null, null)
                is SuiteAppStatus.NotInstalled -> Quad(
                    "доступна ${state.release.tagName}",
                    theme.accent,
                    "[УСТАНОВИТЬ]",
                    state.release
                )
                is SuiteAppStatus.UpdateAvailable -> Quad(
                    "доступно обновление ${state.release.tagName}",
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
                    minHeight = (44 * dp).toInt()
                    setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                    background = ThemeManager.chipDrawable(theme, dp)
                    setTextColor(theme.accent)
                    ThemeManager.attachPressScale(this)
                    setOnClickListener { showSuiteInstallDialog(app, installedVer, actionRelease) }
                }
                bottomRow.addView(actionBtn)
            }

            card.addView(bottomRow)
            suiteAppsContainer.addView(card)
        }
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
        btnCheckUpdate.text = "[...] Проверка всех приложений..."
        btnCheckUpdate.setTextColor(theme.textSecondary)
        txtUpdateStatus.visibility = View.GONE

        AppUpdater.SUITE_APPS.forEach { suiteStates[it.id] = SuiteAppStatus.Checking }
        renderSuiteApps()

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
                    renderSuiteApps()
                }
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                checkingAll = false
                btnCheckUpdate.text = "[ПРОВЕРИТЬ ВСЕ]"
                btnCheckUpdate.setTextColor(theme.textPrimary)
            }
        }
    }

    private fun showSuiteInstallDialog(app: SuiteApp, installedVer: String?, release: ReleaseInfo) {
        val sizeMb = if (release.sizeBytes > 0L) {
            String.format(java.util.Locale.US, "%.2f МБ", release.sizeBytes / (1024.0 * 1024.0))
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

        val dp = resources.displayMetrics.density
        val scroll = ScrollView(this).apply {
            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (6 * dp).toInt())
        }
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = message
            setTextColor(theme.textPrimary)
        }
        scroll.addView(tv)

        val actionWord = if (installedVer == null) "Установить" else "Обновить"
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
        renderSuiteApps()
        txtUpdateStatus.text = "Загрузка ${release.apkName}..."
        txtUpdateStatus.setTextColor(theme.textSecondary)
        txtUpdateStatus.visibility = View.VISIBLE

        val uaVersion = BuildConfig.VERSION_NAME
        bgExecutor.execute {
            try {
                val apkFile = AppUpdater.downloadApk(
                    context = applicationContext,
                    release = release,
                    currentVersion = uaVersion,
                    appPrefix = app.id
                ) { pct ->
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        suiteStates[app.id] = SuiteAppStatus.Downloading(pct)
                        renderSuiteApps()
                    }
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    downloadingAppId = null
                    val installedVer = if (app.packageName == packageName) uaVersion
                    else AppUpdater.getInstalledVersion(this, app.packageName)
                    suiteStates[app.id] = AppUpdater.resolveSuiteStatus(installedVer, release)
                    renderSuiteApps()

                    val started = AppUpdater.installApk(this, apkFile)
                    if (started) {
                        txtUpdateStatus.text = "Запущен установщик ${app.displayName} ${release.tagName}"
                        txtUpdateStatus.setTextColor(theme.accent)
                    } else {
                        pendingInstallApk = apkFile
                        txtUpdateStatus.text = "Разрешите установку из этого источника — установка продолжится автоматически"
                        txtUpdateStatus.setTextColor(theme.warn)
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    downloadingAppId = null
                    suiteStates[app.id] = SuiteAppStatus.Error(e.message ?: "ошибка загрузки")
                    renderSuiteApps()
                    txtUpdateStatus.text = "Ошибка загрузки ${app.displayName}: ${e.message ?: "неизвестная ошибка"}"
                    txtUpdateStatus.setTextColor(theme.danger)
                }
            }
        }
    }

    companion object {
        private const val REQ_CALENDAR = 101
        private const val REQ_POST_NOTIF = 105
    }
}
