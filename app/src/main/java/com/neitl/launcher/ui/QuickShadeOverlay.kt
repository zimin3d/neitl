package com.neitl.launcher.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.NotifItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.service.NeitlNotificationService
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs

class QuickShadeOverlay(
    private val activity: Activity,
    private val host: FrameLayout,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val timeFmt: SimpleDateFormat,
    private val onOpenClock: () -> Unit
) {
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)
    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0

    private var scrimView: View? = null
    private var panelCard: LinearLayout? = null
    private var headerTimeView: TextView? = null
    private var togglesGrid: LinearLayout? = null
    private var brightnessBox: LinearLayout? = null
    private var notifHeaderCount: TextView? = null
    private var notifClearBtn: TextView? = null
    private var notifListContainer: LinearLayout? = null

    private var torchOn = false
    private var torchCameraId: String? = null
    private var torchCallbackRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val cameraManager: CameraManager? by lazy {
        activity.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null || cameraId == torchCameraId) {
                torchOn = enabled
                if (isOpen) {
                    mainHandler.post { renderToggles() }
                }
            }
        }
    }

    var isOpen: Boolean = false
        private set

    init {
        registerTorchCallback()
    }

    private fun registerTorchCallback() {
        val cm = cameraManager ?: return
        try {
            torchCameraId = findFlashCameraId(cm)
            if (torchCameraId != null && !torchCallbackRegistered) {
                cm.registerTorchCallback(torchCallback, mainHandler)
                torchCallbackRegistered = true
            }
        } catch (_: Exception) {
        }
    }

    private fun findFlashCameraId(cm: CameraManager): String? {
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        if (torchCallbackRegistered) {
            try {
                cameraManager?.unregisterTorchCallback(torchCallback)
            } catch (_: Exception) {
            }
            torchCallbackRegistered = false
        }
    }

    fun updateInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insetLeft = left
        insetTop = top
        insetRight = right
        insetBottom = bottom
        if (isOpen) {
            applyPanelPadding()
        }
    }

    fun applyTheme(palette: ThemePalette) {
        theme = palette
        if (isOpen) {
            buildUi()
            refreshContent()
        }
    }

    fun onNotificationsUpdated(items: List<NotifItem>) {
        if (isOpen) {
            renderNotifications(items)
        }
    }

    fun open() {
        if (isOpen) return
        theme = ThemeManager.palette(prefs.getThemeId())
        isOpen = true
        buildUi()
        refreshContent()
        ThemeManager.applyTypography(host, prefs.getFontScale(), prefs.isBoldText())

        host.visibility = View.VISIBLE
        scrimView?.alpha = 0f
        scrimView?.animate()?.alpha(1f)?.setDuration(160L)?.start()

        val card = panelCard ?: return
        card.alpha = 0f
        card.translationY = -dp(56).toFloat()
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        scrimView?.animate()?.alpha(0f)?.setDuration(140L)?.start()
        val card = panelCard
        if (card == null) {
            host.visibility = View.GONE
            return
        }
        card.animate()
            .alpha(0f)
            .translationY(-dp(48).toFloat())
            .setDuration(150L)
            .withEndAction {
                if (!isOpen) {
                    host.visibility = View.GONE
                }
            }
            .start()
    }

    private fun buildUi() {
        host.removeAllViews()
        val density = activity.resources.displayMetrics.density
        val widthDp = activity.resources.configuration.screenWidthDp
        val tablet = widthDp >= 720

        // Dimmed backdrop
        val scrim = View(activity).apply {
            setBackgroundColor(0xB8000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { close() }
        }
        scrimView = scrim
        host.addView(scrim)

        // Centered/top terminal shade panel
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = GradientDrawable().apply {
                setColor(theme.surface)
                setStroke(dp(1).coerceAtLeast(1), theme.border)
                cornerRadii = floatArrayOf(
                    0f, 0f,
                    0f, 0f,
                    8f * density, 8f * density,
                    8f * density, 8f * density
                )
            }
            layoutParams = FrameLayout.LayoutParams(
                if (tablet) dp(560) else FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        }
        panelCard = panel
        applyPanelPadding()

        // Top header row: NEITL SHADE + clock + [✕]
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val titleTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            letterSpacing = 0.08f
            text = "NEITL SHADE"
            setTextColor(theme.accent)
        }
        headerTimeView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(theme.textSecondary)
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            text = "[✕]"
            contentDescription = "Закрыть быструю шторку"
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(44)
            background = ThemeManager.rowRippleDrawable(theme)
            setTextColor(theme.textPrimary)
            setOnClickListener { close() }
        }
        header.addView(titleTv)
        header.addView(headerTimeView)
        header.addView(btnClose)
        attachSwipeUpToDismiss(header)
        panel.addView(header)

        // Scrollable inner body so small screens never clip notifications
        val maxBodyHeight = (activity.resources.displayMetrics.heightPixels * 0.72f).toInt()
        val scroll = ScrollView(activity).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 1. Quick Toggles grid
        togglesGrid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(10))
        }
        body.addView(togglesGrid)

        // Divider
        body.addView(makeDivider())

        // 2. Brightness section
        brightnessBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        body.addView(brightnessBox)

        // Divider
        body.addView(makeDivider())

        // 3. Notifications section
        val notifHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        notifHeaderCount = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        notifClearBtn = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "[ОЧИСТИТЬ]"
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = ThemeManager.rowRippleDrawable(theme)
            setTextColor(theme.textSecondary)
            setOnClickListener {
                NeitlNotificationService.currentItems
                    .filter { it.isClearable }
                    .forEach { NeitlNotificationService.dismiss(it.key) }
            }
        }
        notifHeader.addView(notifHeaderCount)
        notifHeader.addView(notifClearBtn)
        body.addView(notifHeader)

        notifListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        body.addView(notifListContainer)

        scroll.addView(body)
        // Cap scroll height on compact screens
        scroll.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            if ((bottom - top) > maxBodyHeight && v.layoutParams.height != maxBodyHeight) {
                v.layoutParams = v.layoutParams.apply { height = maxBodyHeight }
            }
        }
        panel.addView(scroll)

        // Bottom swipe-up handle
        val handle = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            text = "─── ▲ ───"
            contentDescription = "Свернуть шторку"
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setTextColor(theme.textMuted)
            setOnClickListener { close() }
        }
        attachSwipeUpToDismiss(handle)
        panel.addView(handle)

        host.addView(panel)
    }

    private fun applyPanelPadding() {
        val hPad = dp(if (activity.resources.configuration.screenWidthDp >= 720) 20 else 14)
        panelCard?.setPadding(
            hPad + insetLeft,
            dp(10) + insetTop,
            hPad + insetRight,
            dp(8)
        )
    }

    private fun refreshContent() {
        headerTimeView?.text = timeFmt.format(Date())
        renderToggles()
        renderBrightness()
        renderNotifications(NeitlNotificationService.currentItems)
    }

    private fun renderToggles() {
        val grid = togglesGrid ?: return
        grid.removeAllViews()

        val audio = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = audio?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        val ringerActive = ringerMode == AudioManager.RINGER_MODE_NORMAL
        val ringerLabel = when (ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "ТИХИЙ"
            AudioManager.RINGER_MODE_VIBRATE -> "ВИБРО"
            else -> "ЗВУК"
        }

        val autoRotate = try {
            Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        } catch (_: Exception) {
            false
        }

        val chips = listOf(
            ToggleSpec(
                label = if (torchOn) "☀ ФОН:ВКЛ" else "☀ ФОНАРИК",
                active = torchOn,
                desc = "Фонарик"
            ) { toggleFlashlight() },
            ToggleSpec(
                label = if (ringerActive) "♪ $ringerLabel" else "✕ $ringerLabel",
                active = ringerActive,
                desc = "Режим звука"
            ) { toggleRingerMode() },
            ToggleSpec(
                label = if (autoRotate) "↻ ПОВОРОТ" else "⊘ ПОВОРОТ",
                active = autoRotate,
                desc = "Автоповорот экрана"
            ) { toggleAutoRotate() },
            ToggleSpec(
                label = "◈ WI-FI",
                active = false,
                desc = "Настройки Wi-Fi"
            ) { openWifiPanel() },
            ToggleSpec(
                label = "⌘ BT",
                active = false,
                desc = "Настройки Bluetooth"
            ) { openBluetoothSettings() },
            ToggleSpec(
                label = "⏰ ЧАСЫ",
                active = false,
                desc = "Будильник и часы"
            ) {
                close()
                onOpenClock()
            }
        )

        val cols = if (activity.resources.configuration.screenWidthDp >= 720) 6 else 3
        val rows = chips.chunked(cols)
        val density = activity.resources.displayMetrics.density

        rows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rIdx < rows.lastIndex) bottomMargin = dp(6)
                }
            }
            rowItems.forEachIndexed { cIdx, spec ->
                val chip = TextView(activity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = if (activity.resources.configuration.screenWidthDp <= 340) 10.5f else 11.5f
                    text = spec.label
                    contentDescription = spec.desc
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    minHeight = dp(46)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    background = ThemeManager.chipDrawable(theme, density)
                    setTextColor(if (spec.active) theme.accent else theme.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        if (cIdx < rowItems.lastIndex) marginEnd = dp(6)
                    }
                    ThemeManager.attachPressScale(this)
                    setOnClickListener { spec.onClick() }
                }
                row.addView(chip)
            }
            grid.addView(row)
        }
        ThemeManager.applyTypography(grid, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun renderBrightness() {
        val box = brightnessBox ?: return
        box.removeAllViews()
        val density = activity.resources.displayMetrics.density
        val canWrite = Settings.System.canWrite(activity)

        if (!canWrite) {
            val btn = TextView(activity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "[→] Разрешить управление яркостью"
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(44)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = ThemeManager.chipDrawable(theme, density)
                setTextColor(theme.textSecondary)
                ThemeManager.attachPressScale(this)
                setOnClickListener { openWriteSettingsPermission() }
            }
            box.addView(btn)
            return
        }

        val currentVal = try {
            Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        } catch (_: Exception) {
            128
        }.coerceIn(10, 255)

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val label = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "☀"
            setTextColor(theme.textSecondary)
            setPadding(0, 0, dp(8), 0)
        }

        val pctView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "${(currentVal * 100) / 255}%"
            minWidth = dp(40)
            gravity = Gravity.END
            setTextColor(theme.textSecondary)
        }

        val seek = SeekBar(activity).apply {
            max = 245 // maps to 10..255
            progress = (currentVal - 10).coerceIn(0, 245)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            @Suppress("DEPRECATION")
            progressDrawable?.setColorFilter(theme.accent, PorterDuff.Mode.SRC_IN)
            @Suppress("DEPRECATION")
            thumb?.setColorFilter(theme.accent, PorterDuff.Mode.SRC_IN)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val value = (progress + 10).coerceIn(10, 255)
                    pctView.text = "${(value * 100) / 255}%"
                    try {
                        Settings.System.putInt(
                            activity.contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                        )
                        Settings.System.putInt(
                            activity.contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS,
                            value
                        )
                    } catch (_: Exception) {
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        row.addView(label)
        row.addView(seek)
        row.addView(pctView)
        box.addView(row)
    }

    private fun renderNotifications(items: List<NotifItem>) {
        val listBox = notifListContainer ?: return
        listBox.removeAllViews()
        val density = activity.resources.displayMetrics.density

        val hasPerm = NeitlNotificationService.isPermissionGranted(activity)
        notifHeaderCount?.text = "УВЕДОМЛЕНИЯ (${items.size})"
        val hasClearable = items.any { it.isClearable }
        notifClearBtn?.visibility = if (hasPerm && hasClearable) View.VISIBLE else View.GONE

        if (!hasPerm) {
            val btn = TextView(activity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "[→] Включить доступ к уведомлениям"
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(44)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = ThemeManager.chipDrawable(theme, density)
                setTextColor(theme.textSecondary)
                setOnClickListener {
                    close()
                    if (prefs.isBlockSystemSettingsEnabled()) {
                        Toast.makeText(activity, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    try {
                        activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
            listBox.addView(btn)
            return
        }

        if (items.isEmpty()) {
            val empty = TextView(activity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "Нет активных уведомлений"
                setTextColor(theme.textMuted)
                setPadding(0, dp(4), 0, dp(4))
            }
            listBox.addView(empty)
            return
        }

        items.take(6).forEach { item ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ThemeManager.inputDrawable(theme, density)
                setPadding(dp(10), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(5)
                }
            }

            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    close()
                    if (prefs.isPackageBlocked(item.packageName, appRepo.getOtherHomeLaunchers())) {
                        Toast.makeText(activity, "Приложение ограничено", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    try {
                        val pi = item.contentIntent
                        if (pi != null) {
                            pi.send()
                        } else {
                            appRepo.launch(item.packageName, prefs)
                        }
                    } catch (_: Exception) {
                        appRepo.launch(item.packageName, prefs)
                    }
                }
            }

            val topLine = TextView(activity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = "${item.appName} · ${item.title.ifEmpty { item.text }}"
                setTextColor(theme.textPrimary)
            }
            textCol.addView(topLine)

            if (item.title.isNotEmpty() && item.text.isNotEmpty()) {
                val subLine = TextView(activity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    text = item.text
                    setTextColor(theme.textSecondary)
                }
                textCol.addView(subLine)
            }
            row.addView(textCol)

            if (item.isClearable) {
                val dismissBtn = TextView(activity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 15f
                    text = "×"
                    contentDescription = "Скрыть уведомление"
                    gravity = Gravity.CENTER
                    minWidth = dp(44)
                    minHeight = dp(44)
                    background = ThemeManager.rowRippleDrawable(theme)
                    setTextColor(theme.textMuted)
                    setOnClickListener { NeitlNotificationService.dismiss(item.key) }
                }
                row.addView(dismissBtn)
            }
            listBox.addView(row)
        }
        ThemeManager.applyTypography(listBox, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun toggleFlashlight() {
        val cm = cameraManager
        val camId = torchCameraId ?: cm?.let { findFlashCameraId(it) }?.also { torchCameraId = it }
        if (cm == null || camId == null) {
            Toast.makeText(activity, "Вспышка недоступна", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val next = !torchOn
            cm.setTorchMode(camId, next)
            torchOn = next
            renderToggles()
        } catch (_: Exception) {
            Toast.makeText(activity, "Не удалось переключить фонарик", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleRingerMode() {
        val audio = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val next = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        try {
            audio.ringerMode = next
            renderToggles()
        } catch (_: SecurityException) {
            // DND restriction on API 26+ when entering RINGER_MODE_SILENT
            try {
                audio.ringerMode = if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                    AudioManager.RINGER_MODE_VIBRATE
                } else {
                    AudioManager.RINGER_MODE_NORMAL
                }
                renderToggles()
            } catch (_: Exception) {
                if (!prefs.isBlockSystemSettingsEnabled()) {
                    try {
                        activity.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun toggleAutoRotate() {
        if (!Settings.System.canWrite(activity)) {
            if (prefs.isBlockSystemSettingsEnabled()) {
                Toast.makeText(activity, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
                return
            }
            close()
            try {
                activity.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
            }
            return
        }
        try {
            val cur = Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            if (cur == 1) {
                @Suppress("DEPRECATION")
                val rot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    activity.display?.rotation ?: android.view.Surface.ROTATION_0
                } else {
                    activity.windowManager.defaultDisplay.rotation
                }
                Settings.System.putInt(activity.contentResolver, Settings.System.USER_ROTATION, rot)
                Settings.System.putInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            } else {
                Settings.System.putInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
            }
            renderToggles()
        } catch (_: Exception) {
        }
    }

    private fun openWifiPanel() {
        if (prefs.isBlockSystemSettingsEnabled()) {
            Toast.makeText(activity, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
            return
        }
        close()
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        try {
            activity.startActivity(intent)
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun openBluetoothSettings() {
        if (prefs.isBlockSystemSettingsEnabled()) {
            Toast.makeText(activity, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
            return
        }
        close()
        try {
            activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: Exception) {
        }
    }

    private fun openWriteSettingsPermission() {
        if (prefs.isBlockSystemSettingsEnabled()) {
            Toast.makeText(activity, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
            return
        }
        close()
        try {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${activity.packageName}"))
            )
        } catch (_: Exception) {
        }
    }

    private fun attachSwipeUpToDismiss(view: View) {
        var startY = 0f
        var startX = 0f
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = ev.rawY
                    startX = ev.rawX
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = startY - ev.rawY
                    val dx = abs(ev.rawX - startX)
                    if (dy > dp(48) && dy > dx * 1.4f) {
                        close()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun makeDivider(): View = View(activity).apply {
        setBackgroundColor(theme.border)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1)
        )
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private data class ToggleSpec(
        val label: String,
        val active: Boolean,
        val desc: String,
        val onClick: () -> Unit
    )
}
