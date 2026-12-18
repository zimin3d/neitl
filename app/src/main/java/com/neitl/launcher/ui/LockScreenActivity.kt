package com.neitl.launcher.ui

import android.app.KeyguardManager
import android.app.Notification
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.neitl.launcher.R
import com.neitl.launcher.data.LockType
import com.neitl.launcher.data.MediaState
import com.neitl.launcher.data.NotifItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.provider.MediaProvider
import com.neitl.launcher.provider.SystemStatusProvider
import com.neitl.launcher.service.NeitlNotificationService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class LockScreenActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var systemProvider: SystemStatusProvider
    private lateinit var calendarProvider: CalendarProvider
    private lateinit var mediaProvider: MediaProvider

    private lateinit var rootView: LinearLayout
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var batteryView: TextView
    private lateinit var nextEventView: TextView
    private lateinit var mediaBox: LinearLayout
    private lateinit var mediaTitleView: TextView
    private lateinit var mediaPlayBtn: TextView
    private lateinit var notifContainer: LinearLayout
    private lateinit var torchBtn: TextView

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ruLocale = Locale("ru", "RU")
    private val timeFmt = SimpleDateFormat("HH:mm", ruLocale)
    private val dateFmt = SimpleDateFormat("EEE, dd MMM", ruLocale)

    private var lockType: LockType = LockType.SWIPE
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)
    private var touchStartY = 0f
    private var receiverRegistered = false
    private var torchOn = false
    private var pinBuffer = StringBuilder()
    @Volatile
    private var isVerifying = false

    private val tickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateTimeAndBattery()
        }
    }

    private val notifListener: (List<NotifItem>) -> Unit = { items ->
        renderNotifications(items)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }

        prefs = Prefs(this)
        prefs.applyOrientation(this)
        theme = ThemeManager.palette(prefs.getThemeId())
        ThemeManager.applySystemBars(this, theme)
        lockType = if (prefs.hasLockSecret()) prefs.getLockType() else LockType.SWIPE
        if (lockType != LockType.SWIPE) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        systemProvider = SystemStatusProvider(this)
        calendarProvider = CalendarProvider(this)
        mediaProvider = MediaProvider(this) { state -> renderMedia(state) }

        buildUi()
        ThemeManager.applyTypography(rootView, prefs.getFontScale(), prefs.isBoldText())
        setContentView(rootView)

        applyRootPadding(0, 0, 0, 0)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            applyRootPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootView)
    }

    private fun applyRootPadding(barsLeft: Int, barsTop: Int, barsRight: Int, barsBottom: Int) {
        val cfg = resources.configuration
        val w = cfg.screenWidthDp
        val isLand = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE || cfg.screenWidthDp > cfg.screenHeightDp
        val shortH = cfg.screenHeightDp < 460
        val hPad = when {
            isLand && shortH -> 14
            w >= 600 && !isLand -> ((w - 600) / 2).coerceAtLeast(28)
            w <= 340 -> 14
            else -> 20
        }
        val topPad = if (shortH || w <= 340) 8 else 22
        val botPad = if (shortH || w <= 340) 8 else 18
        rootView.setPadding(
            barsLeft + dp(hPad),
            barsTop + dp(topPad),
            barsRight + dp(hPad),
            barsBottom + dp(botPad)
        )
    }

    override fun onResume() {
        super.onResume()
        isShowing = true
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            ContextCompat.registerReceiver(this, tickReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        NeitlNotificationService.addListener(notifListener)
        NeitlNotificationService.requestRefresh()
        mediaProvider.start()

        updateTimeAndBattery()
        updateNextEvent()
    }

    override fun onPause() {
        super.onPause()
        isShowing = false
        NeitlNotificationService.removeListener(notifListener)
        mediaProvider.stop()
        if (receiverRegistered) {
            try {
                unregisterReceiver(tickReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        bgExecutor.shutdownNow()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        // Stay locked on accidental back press
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (lockType == LockType.SWIPE) {
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> touchStartY = ev.rawY
                MotionEvent.ACTION_UP -> {
                    val deltaY = touchStartY - ev.rawY
                    if (deltaY > dp(100)) {
                        unlock()
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun verifySecretAsync(
        candidate: String,
        onChecking: () -> Unit,
        onResult: (Boolean) -> Unit
    ) {
        if (isVerifying || bgExecutor.isShutdown) return
        isVerifying = true
        onChecking()
        try {
            bgExecutor.execute {
                val ok = prefs.verifyLockSecret(candidate)
                mainHandler.post {
                    isVerifying = false
                    if (!isFinishing && !isDestroyed) {
                        onResult(ok)
                    }
                }
            }
        } catch (_: Exception) {
            isVerifying = false
        }
    }

    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        finishNoAnim()
                    }
                }
            )
        } else {
            finishNoAnim()
        }
    }

    private fun finishNoAnim() {
        isUnlockedSession = true
        isShowing = false
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun buildUi() {
        val cfg = resources.configuration
        val compact = cfg.screenWidthDp <= 340
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE || cfg.screenWidthDp > cfg.screenHeightDp
        val shortH = cfg.screenHeightDp < 460
        val needsInput = lockType != LockType.SWIPE

        rootView = LinearLayout(this).apply {
            orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.bg_black))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top clock block
        clockView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                isLandscape && shortH -> 34f
                isLandscape -> 42f
                compact && needsInput -> 38f
                compact -> 48f
                needsInput -> 48f
                else -> 62f
            }
            setTextColor(color(R.color.text_primary))
            includeFontPadding = false
        }

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(if (shortH) 4 else 8))
        }

        dateView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compact || shortH) 11.5f else 13.5f
            setTextColor(color(R.color.text_secondary))
        }

        batteryView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compact || shortH) 11.5f else 13f
            setPadding(dp(10), 0, 0, 0)
            setTextColor(color(R.color.text_muted))
        }

        metaRow.addView(dateView)
        metaRow.addView(batteryView)

        nextEventView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 11f else 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(color(R.color.text_secondary))
            setPadding(0, 0, 0, dp(if (shortH) 4 else 8))
            visibility = View.GONE
        }

        // Media box (auto-hidden when inactive)
        mediaBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = chipBg()
            setPadding(dp(10), dp(4), dp(4), dp(4))
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(if (shortH) 4 else 8)
            layoutParams = lp
        }

        mediaTitleView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(color(R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnPrev = makeMediaBtn("|<", "Предыдущий трек") { mediaProvider.previous() }
        mediaPlayBtn = makeMediaBtn("||", "Пауза или воспроизведение") { mediaProvider.playPause() }
        val btnNext = makeMediaBtn(">|", "Следующий трек") { mediaProvider.next() }
        mediaBox.addView(mediaTitleView)
        mediaBox.addView(btnPrev)
        mediaBox.addView(mediaPlayBtn)
        mediaBox.addView(btnNext)

        // Scrollable notifications list so it never pushes unlock controls off-screen
        notifContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val notifScroll = ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(notifContainer)
        }

        val unlockView = when (lockType) {
            LockType.SWIPE -> buildSwipeUnlockBar()
            LockType.PIN -> buildPinPad(compact || shortH, shortH)
            LockType.PATTERN -> buildPatternArea(isLandscape, shortH)
            LockType.PASSWORD -> buildPasswordArea()
        }

        val quickActions = buildQuickActionsRow(compact = shortH)

        if (isLandscape) {
            // 2-column horizontal split for landscape (e.g. 854x384):
            // Left: clock/date/battery/media/notifications + quick actions
            // Right: dynamically sized unlock panel centered with zero clipping
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            leftCol.addView(clockView)
            leftCol.addView(metaRow)
            leftCol.addView(nextEventView)
            leftCol.addView(mediaBox)
            leftCol.addView(notifScroll)
            leftCol.addView(quickActions)

            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            rightCol.addView(unlockView)

            rootView.addView(leftCol)
            rootView.addView(rightCol)
        } else {
            rootView.addView(clockView)
            rootView.addView(metaRow)
            rootView.addView(nextEventView)
            rootView.addView(mediaBox)
            rootView.addView(notifScroll)
            rootView.addView(unlockView)
            rootView.addView(quickActions)
        }
    }

    private fun buildSwipeUnlockBar(): View {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            letterSpacing = 0.08f
            text = "↑  СВАЙП ВВЕРХ ИЛИ НАЖМИТЕ"
            contentDescription = "Разблокировать экран"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = chipBg()
            setTextColor(color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            setOnClickListener { unlock() }
        }
    }

    private fun buildPinPad(compact: Boolean, shortH: Boolean = false): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(if (shortH) 0 else 8)
            }
        }

        val statusView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 15f else 18f
            letterSpacing = 0.25f
            gravity = Gravity.CENTER
            text = "PIN"
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(2), 0, dp(if (shortH) 4 else 8))
        }
        wrapper.addView(statusView)

        val expectedPinLen = prefs.getPinLength()

        val updateDots = {
            if (pinBuffer.isEmpty()) {
                statusView.text = "PIN"
                statusView.setTextColor(color(R.color.text_muted))
            } else {
                statusView.text = "•".repeat(pinBuffer.length)
                statusView.setTextColor(color(R.color.text_primary))
            }
        }

        val submitPin: () -> Unit = {
            if (!isVerifying) {
                val waitSec = prefs.getLockoutRemainingSeconds()
                if (waitSec > 0) {
                    statusView.text = "ПОДОЖДИТЕ ${waitSec}с"
                    statusView.setTextColor(color(R.color.accent_red))
                    pinBuffer.clear()
                } else if (pinBuffer.isNotEmpty()) {
                    val candidate = pinBuffer.toString()
                    pinBuffer.clear()
                    verifySecretAsync(
                        candidate = candidate,
                        onChecking = {
                            statusView.text = "..."
                            statusView.setTextColor(color(R.color.text_muted))
                        },
                        onResult = { ok ->
                            if (ok) {
                                prefs.clearLockFailures()
                                unlock()
                            } else {
                                val locked = prefs.recordLockFailure()
                                statusView.text = if (locked > 0) "БЛОКИРОВКА ${locked}с" else "НЕВЕРНЫЙ PIN"
                                statusView.setTextColor(color(R.color.accent_red))
                                statusView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        }
                    )
                }
            }
        }

        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("⌫", "0", "OK")
        )
        val btnHeight = dp(
            when {
                shortH -> 38
                compact -> 46
                else -> 54
            }
        )
        val rowGap = dp(if (shortH) 4 else 6)

        keys.forEachIndexed { rIdx, rowKeys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rIdx < keys.lastIndex) bottomMargin = rowGap
                }
            }
            rowKeys.forEachIndexed { cIdx, key ->
                val btn = TextView(this).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = if (key == "OK" || key == "⌫") 14f else 19f
                    text = key
                    gravity = Gravity.CENTER
                    background = chipBg()
                    setTextColor(
                        color(
                            when (key) {
                                "OK" -> R.color.accent_green
                                "⌫" -> R.color.text_secondary
                                else -> R.color.text_primary
                            }
                        )
                    )
                    layoutParams = LinearLayout.LayoutParams(0, btnHeight, 1f).apply {
                        if (cIdx < 2) marginEnd = dp(6)
                    }
                    setOnClickListener {
                        if (isVerifying) return@setOnClickListener
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        when (key) {
                            "⌫" -> {
                                if (pinBuffer.isNotEmpty()) pinBuffer.deleteCharAt(pinBuffer.length - 1)
                                updateDots()
                            }
                            "OK" -> submitPin()
                            else -> {
                                val waitSec = prefs.getLockoutRemainingSeconds()
                                if (waitSec > 0) {
                                    statusView.text = "ПОДОЖДИТЕ ${waitSec}с"
                                    statusView.setTextColor(color(R.color.accent_red))
                                    pinBuffer.clear()
                                } else if (pinBuffer.length < 8) {
                                    pinBuffer.append(key)
                                    updateDots()
                                    if (expectedPinLen >= 4 && pinBuffer.length == expectedPinLen) {
                                        submitPin()
                                    }
                                }
                            }
                        }
                    }
                }
                row.addView(btn)
            }
            wrapper.addView(row)
        }

        return wrapper
    }

    private fun buildPatternArea(isLandscape: Boolean = false, shortH: Boolean = false): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (isLandscape) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (!isLandscape) bottomMargin = dp(8)
            }
        }

        val hintView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 10.5f else 11.5f
            text = "НАРИСУЙТЕ ГРАФИЧЕСКИЙ КЛЮЧ"
            gravity = Gravity.CENTER
            setTextColor(color(R.color.text_muted))
            setPadding(0, dp(2), 0, dp(if (shortH) 3 else 6))
        }

        val patternView = PatternLockView(this).apply {
            applyTheme(theme)
            layoutParams = if (isLandscape) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            } else {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
        }
        patternView.onPatternComplete = { seq ->
            if (!isVerifying) {
                val waitSec = prefs.getLockoutRemainingSeconds()
                if (waitSec > 0) {
                    hintView.text = "ПОДОЖДИТЕ ${waitSec}с"
                    hintView.setTextColor(color(R.color.accent_red))
                    patternView.showError()
                } else {
                    verifySecretAsync(
                        candidate = seq,
                        onChecking = {
                            hintView.text = "ПРОВЕРКА..."
                            hintView.setTextColor(color(R.color.text_muted))
                        },
                        onResult = { ok ->
                            if (ok) {
                                prefs.clearLockFailures()
                                unlock()
                            } else {
                                val locked = prefs.recordLockFailure()
                                hintView.text = if (locked > 0) "БЛОКИРОВКА ${locked}с" else "НЕВЕРНЫЙ КЛЮЧ"
                                hintView.setTextColor(color(R.color.accent_red))
                                patternView.showError()
                            }
                        }
                    )
                }
            }
        }

        wrapper.addView(hintView)
        wrapper.addView(patternView)
        return wrapper
    }

    private fun buildPasswordArea(): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "ВВЕДИТЕ ПАРОЛЬ"
            setTextColor(color(R.color.text_muted))
            setPadding(0, 0, 0, dp(6))
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = inputBg()
            setPadding(dp(10), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48))
        }

        val input = EditText(this).apply {
            background = null
            typeface = Typeface.MONOSPACE
            textSize = 14f
            hint = "пароль..."
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_muted))
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val check = {
            if (!isVerifying) {
                val waitSec = prefs.getLockoutRemainingSeconds()
                if (waitSec > 0) {
                    status.text = "ПОДОЖДИТЕ ${waitSec}с"
                    status.setTextColor(color(R.color.accent_red))
                    input.setText("")
                } else {
                    val txt = input.text?.toString().orEmpty()
                    input.setText("")
                    verifySecretAsync(
                        candidate = txt,
                        onChecking = {
                            status.text = "ПРОВЕРКА..."
                            status.setTextColor(color(R.color.text_muted))
                        },
                        onResult = { ok ->
                            if (ok) {
                                prefs.clearLockFailures()
                                unlock()
                            } else {
                                val locked = prefs.recordLockFailure()
                                status.text = if (locked > 0) "БЛОКИРОВКА ${locked}с" else "НЕВЕРНЫЙ ПАРОЛЬ"
                                status.setTextColor(color(R.color.accent_red))
                            }
                        }
                    )
                }
            }
        }

        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                check()
                true
            } else false
        }

        val okBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = "[OK]"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            background = rowBg()
            setTextColor(color(R.color.accent_green))
            setOnClickListener { check() }
        }

        row.addView(input)
        row.addView(okBtn)
        wrapper.addView(status)
        wrapper.addView(row)
        return wrapper
    }

    private fun buildQuickActionsRow(compact: Boolean = false): View {
        val btnH = dp(if (compact) 36 else 42)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val phoneBtn = makeQuickBtn("ТЕЛ", "Телефон", btnH, true) {
            try {
                startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }

        torchBtn = makeQuickBtn("ФОН", "Фонарик", btnH, true) {
            toggleTorch()
        }

        val camBtn = makeQuickBtn("КАМ", "Камера", btnH, false) {
            try {
                startActivity(
                    Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }

        row.addView(phoneBtn)
        row.addView(torchBtn)
        row.addView(camBtn)
        return row
    }

    private fun toggleTorch() {
        val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        try {
            val camId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            torchOn = !torchOn
            cm.setTorchMode(camId, torchOn)
            torchBtn.text = if (torchOn) "ФОН:ВКЛ" else "ФОН"
            torchBtn.setTextColor(color(if (torchOn) R.color.accent_green else R.color.text_secondary))
        } catch (_: Exception) {
        }
    }

    private fun makeQuickBtn(label: String, desc: String, heightPx: Int, addMargin: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = label
            contentDescription = desc
            gravity = Gravity.CENTER
            minHeight = heightPx
            background = chipBg()
            setTextColor(color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                if (addMargin) marginEnd = dp(6)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updateTimeAndBattery() {
        val now = Date()
        clockView.text = timeFmt.format(now)
        dateView.text = dateFmt.format(now).lowercase(ruLocale)
        if (bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val snap = systemProvider.readSnapshot()
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    batteryView.text = if (snap.isCharging) {
                        "CHG ${snap.batteryPercent}%"
                    } else {
                        "${snap.batteryPercent}%"
                    }
                    batteryView.setTextColor(
                        when {
                            snap.isCharging -> color(R.color.accent_green)
                            snap.batteryPercent <= 15 -> color(R.color.accent_red)
                            else -> color(R.color.text_muted)
                        }
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNextEvent() {
        if (bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val next = calendarProvider.getUpcomingEvents(daysAhead = 2, limit = 1).firstOrNull()
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (next == null) {
                        nextEventView.visibility = View.GONE
                    } else {
                        val time = if (next.allDay) "весь день" else timeFmt.format(Date(next.beginMillis))
                        nextEventView.text = "▸ $time · ${next.title}"
                        nextEventView.visibility = View.VISIBLE
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun renderMedia(state: MediaState) {
        if (!state.active) {
            mediaBox.visibility = View.GONE
            return
        }
        mediaBox.visibility = View.VISIBLE
        val sub = if (state.artist.isNotEmpty()) " — ${state.artist}" else ""
        mediaTitleView.text = "♪ ${state.title}$sub"
        mediaPlayBtn.text = if (state.isPlaying) "||" else "▶"
    }

    private fun renderNotifications(items: List<NotifItem>) {
        notifContainer.removeAllViews()
        val maxItems = if (lockType == LockType.SWIPE) 4 else 2
        items.take(maxItems).forEach { n ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rowBg()
                setPadding(0, dp(4), 0, dp(4))
                setOnClickListener {
                    if (lockType == LockType.SWIPE) {
                        try {
                            n.contentIntent?.send()
                        } catch (_: Exception) {
                        }
                        unlock()
                    }
                }
            }
            val meta = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 10.5f
                text = "${n.appName.uppercase(ruLocale)} · ${timeFmt.format(Date(n.postTime))}"
                setTextColor(color(R.color.text_muted))
            }
            val redact = lockType != LockType.SWIPE && n.visibility != Notification.VISIBILITY_PUBLIC
            val title = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = if (redact) "Скрытое уведомление" else n.title.ifEmpty { n.text }
                setTextColor(color(if (redact) R.color.text_muted else R.color.text_primary))
            }
            row.addView(meta)
            row.addView(title)
            notifContainer.addView(row)
        }
    }

    private fun makeMediaBtn(label: String, desc: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = label
            contentDescription = desc
            gravity = Gravity.CENTER
            minWidth = dp(40)
            minHeight = dp(40)
            background = rowBg()
            setTextColor(color(R.color.text_primary))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun chipBg() = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
    private fun inputBg() = ThemeManager.inputDrawable(theme, resources.displayMetrics.density)
    private fun rowBg() = ThemeManager.rowRippleDrawable(theme)

    private fun color(resId: Int): Int = when (resId) {
        R.color.bg_black -> theme.bg
        R.color.bg_surface -> theme.surface
        R.color.bg_chip -> theme.chip
        R.color.bg_chip_pressed -> theme.pressed
        R.color.border_subtle -> theme.border
        R.color.text_primary -> theme.textPrimary
        R.color.text_secondary -> theme.textSecondary
        R.color.text_muted -> theme.textMuted
        R.color.accent_green -> theme.accent
        R.color.accent_amber -> theme.warn
        R.color.accent_red -> theme.danger
        else -> ContextCompat.getColor(this, resId)
    }

    companion object {
        @Volatile
        var isUnlockedSession: Boolean = false

        @Volatile
        var isShowing: Boolean = false
    }
}
