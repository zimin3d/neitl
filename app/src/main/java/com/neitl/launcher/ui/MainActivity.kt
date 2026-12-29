package com.neitl.launcher.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.DragEvent
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neitl.launcher.R
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.NotifItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.provider.CalendarProvider
import com.neitl.launcher.provider.MediaProvider
import com.neitl.launcher.provider.SystemStatusProvider
import com.neitl.launcher.service.LockScreenService
import com.neitl.launcher.service.NeitlNotificationService
import com.neitl.launcher.ui.blocks.CalendarBlockController
import com.neitl.launcher.ui.blocks.FavoritesBlockController
import com.neitl.launcher.ui.blocks.InfoBlocksController
import com.neitl.launcher.ui.blocks.LauncherDialogs
import com.neitl.launcher.ui.blocks.NotesBlockController
import com.neitl.launcher.ui.blocks.NotificationsBlockController
import com.neitl.launcher.ui.blocks.SearchBlockController
import com.neitl.launcher.ui.blocks.SpeedDialBlockController
import com.neitl.launcher.ui.blocks.UiChrome
import com.neitl.launcher.ui.blocks.WidgetsBlockController
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var appRepo: AppRepository
    private lateinit var calendarProvider: CalendarProvider
    private lateinit var systemProvider: SystemStatusProvider
    private lateinit var mediaProvider: MediaProvider

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var feedScroll: ScrollView
    private lateinit var feedContainer: LinearLayout
    private lateinit var quickShade: QuickShadeOverlay
    private lateinit var drawerSearch: EditText
    private lateinit var drawerSearchClear: TextView
    private lateinit var drawerCount: TextView
    private lateinit var drawerAdapter: DrawerAppAdapter

    private lateinit var uiChrome: UiChrome
    private lateinit var dialogs: LauncherDialogs
    private lateinit var searchBlock: SearchBlockController
    private lateinit var favoritesBlock: FavoritesBlockController
    private lateinit var speedDialBlock: SpeedDialBlockController
    private lateinit var notificationsBlock: NotificationsBlockController
    private lateinit var notesBlock: NotesBlockController
    private lateinit var calendarBlock: CalendarBlockController
    private lateinit var widgetsBlock: WidgetsBlockController
    private lateinit var infoBlocks: InfoBlocksController

    private var renderedBlockSignature: String = ""
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)
    private var pullDownStartX = 0f
    private var pullDownStartY = 0f
    private var pullDownEligible = false
    private var isActivityResumed = false
    private var stoppedSinceLastResume = false
    private var pendingQuickstepRecoveryStage = 0
    private var lastResumeUptimeMs = 0L
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ruLocale = Locale("ru", "RU")
    private val timeFmt = SimpleDateFormat("HH:mm", ruLocale)
    private val dateFmt = SimpleDateFormat("EEE, dd MMM", ruLocale)

    /**
     * Workaround for an Android 14/15 OEM Quickstep (e.g. FreemeOS) bug where swiping up
     * while already on a 3rd-party Home launcher causes RecentsTransitionHandler to leave the
     * Home root task layer hidden in SurfaceFlinger after finishTransition().
     * Stage 1 recovers fast swipes (~440ms); Stage 2 catches slower swipes (~740-1100ms)
     * unless the user already interacted with the visible launcher.
     */
    private val quickstepRecoveryRunnable = Runnable {
        if (!isActivityResumed || isFinishing || isDestroyed) return@Runnable
        val nextStage = pendingQuickstepRecoveryStage.coerceIn(1, 2)
        pendingQuickstepRecoveryStage = 0
        val recover = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_HOME)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(EXTRA_SURFACE_RECOVERY_STAGE, nextStage)
        }
        try {
            startActivity(recover)
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } catch (_: Exception) {
        }
    }

    private val systemTickRunnable = object : Runnable {
        override fun run() {
            if (isSystemBlockActive()) {
                infoBlocks.updateSystem()
                mainHandler.postDelayed(this, SYSTEM_TICK_MS)
            }
        }
    }

    private val timeAndBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            infoBlocks.updateClockAndBattery(intent)
            if (intent?.action == Intent.ACTION_TIME_TICK ||
                intent?.action == Intent.ACTION_TIME_CHANGED ||
                intent?.action == Intent.ACTION_TIMEZONE_CHANGED
            ) {
                val quietNow = prefs.isQuietHoursActiveNow()
                if (quietNow != lastQuietHoursActive) {
                    lastQuietHoursActive = quietNow
                    favoritesBlock.update()
                    updateDrawerList()
                    searchBlock.refreshIfActive()
                }
            }
        }
    }
    private var receiverRegistered = false
    private var lastQuietHoursActive = false

    private val appsChangedListener: () -> Unit = {
        if (!prefs.hasInitializedFavorites() && appRepo.getAllApps().isNotEmpty()) {
            appRepo.seedDefaultFavorites(prefs)
        }
        favoritesBlock.update()
        updateDrawerList()
        searchBlock.refreshIfActive()
    }

    private val notifListener: (List<NotifItem>) -> Unit = { items ->
        notificationsBlock.onNotificationsUpdated(items)
        if (::quickShade.isInitialized) {
            quickShade.onNotificationsUpdated(items)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        prefs.applyOrientation(this)
        appRepo = AppRepository(this)
        calendarProvider = CalendarProvider(this)
        systemProvider = SystemStatusProvider(this)
        mediaProvider = MediaProvider(this) { state ->
            infoBlocks.onMediaUpdated(state)
        }

        drawerLayout = findViewById(R.id.drawerLayout)
        feedScroll = findViewById(R.id.feedScroll)
        feedContainer = findViewById(R.id.feedContainer)
        feedContainer.isFocusable = false
        feedContainer.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        drawerSearch = findViewById(R.id.drawerSearch)
        drawerSearchClear = findViewById(R.id.drawerSearchClear)
        drawerCount = findViewById(R.id.drawerCount)

        uiChrome = UiChrome(
            activity = this,
            prefs = prefs,
            themeProvider = { theme },
            onStartBlockDrag = ::startDraggingBlock
        )

        dialogs = LauncherDialogs(
            activity = this,
            prefs = prefs,
            appRepo = appRepo,
            dp = uiChrome::dp,
            onFavoritesChanged = { favoritesBlock.update() },
            onDrawerChanged = { updateDrawerList() },
            onFolderCreated = { id -> favoritesBlock.expandedFolderId = id },
            onFolderDeleted = { id ->
                if (favoritesBlock.expandedFolderId == id) favoritesBlock.expandedFolderId = null
            }
        )

        searchBlock = SearchBlockController(
            ui = uiChrome,
            prefs = prefs,
            appRepo = appRepo,
            onAppLongClick = dialogs::showAppContextDialog
        )

        favoritesBlock = FavoritesBlockController(
            ui = uiChrome,
            prefs = prefs,
            appRepo = appRepo,
            ruLocale = ruLocale,
            columnCountProvider = ::favoriteColumnCount,
            onAppLongClick = dialogs::showAppContextDialog,
            onFolderLongClick = dialogs::showFolderContextDialog,
            onCreateFolder = dialogs::showCreateFolderDialog,
            onPickFavorites = dialogs::showFavoritePickerDialog,
            onEditFolderApps = dialogs::showFolderAppsPickerDialog,
            onQuietHoursChanged = {
                lastQuietHoursActive = prefs.isQuietHoursActiveNow()
                favoritesBlock.update()
                updateDrawerList()
                searchBlock.refreshIfActive()
            }
        )

        speedDialBlock = SpeedDialBlockController(
            ui = uiChrome,
            prefs = prefs,
            bgExecutor = bgExecutor,
            mainHandler = mainHandler,
            reqCallPhoneCode = REQ_CALL_PHONE
        )

        notificationsBlock = NotificationsBlockController(
            ui = uiChrome,
            prefs = prefs,
            appRepo = appRepo,
            ruLocale = ruLocale,
            timeFmt = timeFmt
        )

        notesBlock = NotesBlockController(
            ui = uiChrome,
            prefs = prefs
        )

        calendarBlock = CalendarBlockController(
            ui = uiChrome,
            calendarProvider = calendarProvider,
            bgExecutor = bgExecutor,
            mainHandler = mainHandler,
            timeFmt = timeFmt,
            readCalReqCode = REQ_CALENDAR,
            writeCalReqCode = REQ_WRITE_CALENDAR
        )

        widgetsBlock = WidgetsBlockController(
            ui = uiChrome,
            prefs = prefs,
            appRepo = appRepo,
            ruLocale = ruLocale,
            isTwoColumnProvider = ::isTwoColumnLayout,
            feedHPadDpProvider = ::feedHorizontalPaddingDp
        )

        infoBlocks = InfoBlocksController(
            ui = uiChrome,
            appRepo = appRepo,
            systemProvider = systemProvider,
            mediaProvider = mediaProvider,
            bgExecutor = bgExecutor,
            mainHandler = mainHandler,
            ruLocale = ruLocale,
            timeFmt = timeFmt,
            dateFmt = dateFmt,
            isTwoColumnProvider = ::isTwoColumnLayout,
            onOpenDrawer = { drawerLayout.openDrawer(GravityCompat.START) },
            onOpenShade = { quickShade.open() }
        )

        quickShade = QuickShadeOverlay(
            activity = this,
            host = findViewById<FrameLayout>(R.id.quickShadeHost),
            prefs = prefs,
            appRepo = appRepo,
            timeFmt = timeFmt,
            onOpenClock = { infoBlocks.openClockApp() }
        )

        setupInsets()
        setupDrawer()

        appRepo.addListener(appsChangedListener)
        appRepo.start()
        LockScreenService.sync(this)

        rebuildFeedIfNeeded()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            intent.getIntExtra(EXTRA_SURFACE_RECOVERY_STAGE, 0) == 1 &&
            isGestureNavigationEnabled()
        ) {
            pendingQuickstepRecoveryStage = 2
        }
    }

    override fun onStart() {
        super.onStart()
        syncLockVisibilityAndGuard()
        widgetsBlock.ensureListening()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !stoppedSinceLastResume &&
            intent.hasCategory(Intent.CATEGORY_HOME) &&
            intent.getIntExtra(EXTRA_SURFACE_RECOVERY_STAGE, 0) == 0 &&
            isGestureNavigationEnabled()
        ) {
            pendingQuickstepRecoveryStage = 1
        }
        syncLockVisibilityAndGuard()
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        stoppedSinceLastResume = false
        lastResumeUptimeMs = android.os.SystemClock.uptimeMillis()
        mainHandler.removeCallbacks(quickstepRecoveryRunnable)
        if (syncLockVisibilityAndGuard()) {
            pendingQuickstepRecoveryStage = 0
            return
        }
        if (pendingQuickstepRecoveryStage in 1..2) {
            val scale = try {
                Settings.Global.getFloat(contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
            } catch (_: Exception) {
                1f
            }.coerceIn(0.25f, 2f)
            val delayMs = if (pendingQuickstepRecoveryStage == 1) {
                (480L + (240L * scale)).toLong()
            } else {
                (550L + (250L * scale)).toLong()
            }
            mainHandler.postDelayed(quickstepRecoveryRunnable, delayMs)
        }
        prefs.applyOrientation(this)
        rebuildFeedIfNeeded()
        widgetsBlock.ensureListening()

        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                timeAndBatteryReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }

        NeitlNotificationService.addListener(notifListener)
        NeitlNotificationService.requestRefresh()
        mediaProvider.start()

        refreshAllBlocks()
        updateDrawerList()
        searchBlock.clearFocus()
        if (!feedContainer.isInTouchMode) {
            focusFirstFeedItem()
        }

        mainHandler.removeCallbacks(systemTickRunnable)
        if (isSystemBlockActive()) {
            mainHandler.postDelayed(systemTickRunnable, SYSTEM_TICK_MS)
        }
    }

    private fun isSystemBlockActive(): Boolean =
        prefs.isBlockEnabled(BlockType.SYSTEM) && !prefs.isBlockCollapsed(BlockType.SYSTEM)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::appRepo.isInitialized) {
            appRepo.trimMemory(level)
        }
        if (::calendarProvider.isInitialized && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            calendarProvider.invalidateCache()
        }
    }

    override fun onPause() {
        super.onPause()
        isActivityResumed = false
        pendingQuickstepRecoveryStage = 0
        mainHandler.removeCallbacks(quickstepRecoveryRunnable)
        mainHandler.removeCallbacks(systemTickRunnable)
        NeitlNotificationService.removeListener(notifListener)
        mediaProvider.stop()
        if (receiverRegistered) {
            try {
                unregisterReceiver(timeAndBatteryReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
    }

    override fun onStop() {
        super.onStop()
        stoppedSinceLastResume = true
        pendingQuickstepRecoveryStage = 0
        mainHandler.removeCallbacks(quickstepRecoveryRunnable)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (prefs.isLockScreenEnabled() && pm != null && !pm.isInteractive) {
            LockScreenActivity.isUnlockedSession = false
            drawerLayout.visibility = View.INVISIBLE
        }
        widgetsBlock.stopListening()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        if (::quickShade.isInitialized) {
            quickShade.release()
        }
        widgetsBlock.onDestroy()
        appRepo.removeListener(appsChangedListener)
        appRepo.stop()
        bgExecutor.shutdownNow()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val elapsed = android.os.SystemClock.uptimeMillis() - lastResumeUptimeMs
            val cancelThreshold = if (pendingQuickstepRecoveryStage == 2) 150L else 480L
            if (elapsed > cancelThreshold) {
                pendingQuickstepRecoveryStage = 0
                mainHandler.removeCallbacks(quickstepRecoveryRunnable)
            }
        }
        if (::quickShade.isInitialized && ::feedScroll.isInitialized) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pullDownStartX = ev.rawX
                    pullDownStartY = ev.rawY
                    pullDownEligible = !quickShade.isOpen &&
                        !drawerLayout.isDrawerOpen(GravityCompat.START) &&
                        feedScroll.scrollY == 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pullDownEligible) {
                        val dy = ev.rawY - pullDownStartY
                        val dx = abs(ev.rawX - pullDownStartX)
                        if (feedScroll.scrollY > 0 || dy < -uiChrome.dp(12)) {
                            pullDownEligible = false
                        } else if (dy > uiChrome.dp(72) && dy > dx * 1.5f) {
                            pullDownEligible = false
                            quickShade.open()
                            val cancel = MotionEvent.obtain(ev).apply {
                                action = MotionEvent.ACTION_CANCEL
                            }
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pullDownEligible = false
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val savedQuery = searchBlock.currentQuery()
        rebuildFeedIfNeeded(force = true)
        refreshAllBlocks()
        updateDrawerList()
        searchBlock.restoreQuery(savedQuery)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START)
            } else {
                drawerLayout.openDrawer(GravityCompat.START)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun focusFirstFeedItem() {
        feedContainer.post {
            val focusables = ArrayList<View>()
            feedContainer.addFocusables(focusables, View.FOCUS_DOWN)
            val target = focusables.firstOrNull { it.isShown && it !is EditText }
                ?: focusables.firstOrNull { it.isShown }
            target?.requestFocus()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            ::quickShade.isInitialized && quickShade.isOpen -> {
                quickShade.close()
            }
            drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                drawerLayout.closeDrawer(GravityCompat.START)
            }
            searchBlock.clearIfActive() -> Unit
            favoritesBlock.collapseExpandedFolder() -> Unit
            else -> {
                feedScroll.smoothScrollTo(0, 0)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CALENDAR && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            calendarBlock.update(forceRefresh = true)
        } else if (requestCode == REQ_WRITE_CALENDAR) {
            val writeGranted = permissions.indices.any { i ->
                permissions[i] == android.Manifest.permission.WRITE_CALENDAR &&
                    grantResults.getOrNull(i) == PackageManager.PERMISSION_GRANTED
            }
            calendarBlock.onWritePermissionResult(writeGranted)
        } else if (requestCode == REQ_CALL_PHONE) {
            val callGranted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            speedDialBlock.onCallPhonePermissionResult(callGranted)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        widgetsBlock.handleActivityResult(requestCode, resultCode, data)
    }

    private fun refreshAllBlocks() {
        lastQuietHoursActive = prefs.isQuietHoursActiveNow()
        infoBlocks.updateClockAndBattery()
        infoBlocks.updateWeather()
        favoritesBlock.update()
        speedDialBlock.update()
        infoBlocks.updateMedia()
        notificationsBlock.update()
        notesBlock.update()
        calendarBlock.update()
        widgetsBlock.update()
        if (isSystemBlockActive()) {
            infoBlocks.updateSystem()
        }
        ThemeManager.applyTypography(drawerLayout, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun syncLockVisibilityAndGuard(): Boolean {
        if (prefs.isLockScreenEnabled() && !LockScreenActivity.isUnlockedSession) {
            drawerLayout.visibility = View.INVISIBLE
            if (!LockScreenActivity.isShowing) {
                val lockIntent = Intent(this, LockScreenActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                }
                try {
                    startActivity(lockIntent)
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                } catch (_: Exception) {
                }
            }
            return true
        }
        if (drawerLayout.visibility != View.VISIBLE) {
            drawerLayout.visibility = View.VISIBLE
        }
        return false
    }

    private fun setupInsets() {
        val feedScroll = findViewById<ScrollView>(R.id.feedScroll)
        val drawerPanel = findViewById<LinearLayout>(R.id.drawerPanel)
        feedScroll.clipToPadding = false
        feedScroll.setPadding(0, 0, 0, uiChrome.dp(16))

        ViewCompat.setOnApplyWindowInsetsListener(drawerLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            feedScroll.setPadding(bars.left, bars.top, bars.right, bars.bottom + uiChrome.dp(16))
            drawerPanel.setPadding(bars.left, bars.top, 0, bars.bottom)
            quickShade.updateInsets(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(drawerLayout)
    }

    private fun setupDrawer() {
        val recycler = findViewById<RecyclerView>(R.id.drawerRecycler)
        recycler.layoutManager = LinearLayoutManager(this)
        drawerAdapter = DrawerAppAdapter(
            appRepo = appRepo,
            onClick = { app ->
                drawerLayout.closeDrawer(GravityCompat.START)
                appRepo.launch(app.packageName, prefs)
            },
            onLongClick = dialogs::showAppContextDialog
        )
        recycler.adapter = drawerAdapter

        drawerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                drawerSearchClear.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                updateDrawerList()
            }
        })

        drawerSearch.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                val q = drawerSearch.text?.toString().orEmpty().trim()
                val top = if (q.isEmpty()) appRepo.getAllApps().firstOrNull()
                else appRepo.search(q, prefs, 1).firstOrNull()
                if (top != null) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    appRepo.launch(top.packageName, prefs)
                }
                true
            } else false
        }

        drawerSearchClear.setOnClickListener {
            drawerSearch.setText("")
        }

        val drawerPanel = findViewById<LinearLayout>(R.id.drawerPanel)
        drawerPanel.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS

        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                drawerPanel.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                recycler.post { recycler.requestFocus() }
            }

            override fun onDrawerClosed(drawerView: View) {
                if (drawerSearch.text.isNotEmpty()) {
                    drawerSearch.setText("")
                }
                uiChrome.hideKeyboard(drawerSearch)
                drawerPanel.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                if (!feedContainer.isInTouchMode) {
                    focusFirstFeedItem()
                }
            }
        })
    }

    private fun updateDrawerList() {
        val q = drawerSearch.text?.toString().orEmpty().trim()
        val list = if (q.isEmpty()) appRepo.getVisibleApps(prefs) else appRepo.search(q, prefs, 200)
        drawerCount.text = list.size.toString()
        drawerAdapter.applyTypography(prefs.getFontScale(), prefs.isBoldText())
        drawerAdapter.submit(list, prefs.getFavorites().toSet(), prefs.showIcons())
    }

    private fun isTwoColumnLayout(): Boolean {
        val cfg = resources.configuration
        return cfg.orientation == Configuration.ORIENTATION_LANDSCAPE && cfg.screenWidthDp >= 720
    }

    private fun favoriteColumnCount(): Int {
        val w = resources.configuration.screenWidthDp
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return when {
            isTv && w >= 720 -> 4
            !isTwoColumnLayout() && w >= 720 -> 4
            isTwoColumnLayout() || w >= 600 -> 3
            else -> 2
        }
    }

    private fun feedHorizontalPaddingDp(): Int {
        val w = resources.configuration.screenWidthDp
        return when {
            isTwoColumnLayout() || w >= 720 -> 28
            w >= 600 -> 24
            else -> 16
        }
    }

    private fun applyResponsiveChrome() {
        theme = ThemeManager.palette(prefs.getThemeId())
        ThemeManager.applySystemBars(this, theme)

        val feedScroll = findViewById<ScrollView>(R.id.feedScroll)
        val drawerPanel = findViewById<LinearLayout>(R.id.drawerPanel)
        drawerLayout.setBackgroundColor(theme.bg)
        feedScroll.setBackgroundColor(theme.bg)
        drawerPanel.setBackgroundColor(theme.surface)
        drawerCount.setTextColor(theme.textMuted)
        drawerSearch.setTextColor(theme.textPrimary)
        drawerSearch.setHintTextColor(theme.textMuted)
        drawerSearchClear.setTextColor(theme.textSecondary)
        drawerAdapter.applyTheme(theme)
        if (::quickShade.isInitialized) {
            quickShade.applyTheme(theme)
        }

        val w = resources.configuration.screenWidthDp
        val drawerWidthDp = when {
            w >= 840 -> 400
            w >= 600 -> 340
            else -> 300
        }
        drawerPanel.layoutParams = drawerPanel.layoutParams.apply {
            width = uiChrome.dp(drawerWidthDp)
        }

        val hPadDp = feedHorizontalPaddingDp()
        feedContainer.setPadding(uiChrome.dp(hPadDp), uiChrome.dp(12), uiChrome.dp(hPadDp), uiChrome.dp(28))
    }

    private fun rebuildFeedIfNeeded(force: Boolean = false) {
        val blocks = prefs.getVisibleBlocks()
        val widthDp = resources.configuration.screenWidthDp
        val layoutMode = when {
            isTwoColumnLayout() -> "2col"
            widthDp >= 600 -> "tab1col"
            else -> "phone"
        }
        val rightSet = prefs.getRightColumnBlocks()
        val rightSig = rightSet.joinToString(",") { it.id }
        val themeSig = prefs.getThemeId().id
        val hiddenSig = prefs.getHiddenApps().sorted().joinToString(",")
        val parentalSig = "${prefs.isWhitelistModeEnabled()}|${prefs.getAllowedApps().sorted().joinToString(",")}|" +
            "${prefs.isQuietHoursEnabled()}|${prefs.isQuietHoursActiveNow()}|${prefs.isQuietHoursPaused()}|${prefs.getQuietHoursStart()}-${prefs.getQuietHoursEnd()}|" +
            "${prefs.getQuietHoursAllowedApps().sorted().joinToString(",")}"
        val typoSig = "${prefs.getFontScale()}|${prefs.isBoldText()}|${prefs.isBlockSystemSettingsEnabled()}|$hiddenSig|$parentalSig"
        val sig = "$themeSig|$typoSig|$layoutMode:${blocks.joinToString(",") { it.id }}|$rightSig"
        if (!force && sig == renderedBlockSignature) return
        renderedBlockSignature = sig

        applyResponsiveChrome()
        clearBlockRefs()
        feedContainer.removeAllViews()

        if (isTwoColumnLayout()) {
            val hasHeader = BlockType.HEADER in blocks
            val bodyBlocks = blocks.filter { it != BlockType.HEADER }
            val leftBlocks = bodyBlocks.filter { it !in rightSet }
            val rightBlocks = bodyBlocks.filter { it in rightSet }

            if (hasHeader) {
                feedContainer.addView(infoBlocks.buildHeader())
                if (leftBlocks.isNotEmpty() || rightBlocks.isNotEmpty()) {
                    feedContainer.addView(uiChrome.makeDivider())
                }
            }

            if (leftBlocks.isNotEmpty() && rightBlocks.isNotEmpty()) {
                val columnsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val leftCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f)
                }
                appendBlocksTo(leftCol, leftBlocks)

                val vDivider = View(this).apply {
                    setBackgroundColor(uiChrome.color(R.color.border_subtle))
                    layoutParams = LinearLayout.LayoutParams(
                        uiChrome.dp(1),
                        LinearLayout.LayoutParams.MATCH_PARENT
                    ).apply {
                        marginStart = uiChrome.dp(20)
                        marginEnd = uiChrome.dp(20)
                        topMargin = uiChrome.dp(10)
                        bottomMargin = uiChrome.dp(10)
                    }
                }

                val rightCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                appendBlocksTo(rightCol, rightBlocks)

                columnsRow.addView(leftCol)
                columnsRow.addView(vDivider)
                columnsRow.addView(rightCol)
                feedContainer.addView(columnsRow)
            } else {
                appendBlocksTo(feedContainer, leftBlocks + rightBlocks)
            }
        } else {
            appendBlocksTo(feedContainer, blocks)
        }
        ThemeManager.applyTypography(drawerLayout, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun appendBlocksTo(target: LinearLayout, blocks: List<BlockType>) {
        blocks.forEachIndexed { idx, block ->
            val view = when (block) {
                BlockType.HEADER -> infoBlocks.buildHeader()
                BlockType.SEARCH -> searchBlock.build()
                BlockType.FAVORITES -> favoritesBlock.build()
                BlockType.SPEED_DIAL -> speedDialBlock.build()
                BlockType.MEDIA -> infoBlocks.buildMedia()
                BlockType.NOTIFICATIONS -> notificationsBlock.build()
                BlockType.NOTES -> notesBlock.build()
                BlockType.CALENDAR -> calendarBlock.build()
                BlockType.WIDGETS -> widgetsBlock.build()
                BlockType.SYSTEM -> infoBlocks.buildSystem()
            }
            if (block != BlockType.HEADER) {
                attachBlockDropTarget(view, block)
            }
            target.addView(view)
            if (idx < blocks.lastIndex && block != BlockType.MEDIA) {
                target.addView(uiChrome.makeDivider())
            }
        }
    }

    private fun attachBlockDropTarget(blockView: View, targetType: BlockType) {
        blockView.setOnDragListener { v, event ->
            val dragged = event.localState as? BlockType ?: return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> {
                    if (dragged != targetType) {
                        v.setBackgroundColor(theme.dropHighlight)
                    }
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    v.setBackgroundColor(0x00000000)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.setBackgroundColor(0x00000000)
                    if (dragged != targetType) {
                        if (isTwoColumnLayout()) {
                            val targetInRight = targetType in prefs.getRightColumnBlocks()
                            prefs.setBlockColumn(dragged, targetInRight)
                        }
                        prefs.moveBlockTo(dragged, targetType)
                        val savedQuery = searchBlock.currentQuery()
                        rebuildFeedIfNeeded(force = true)
                        refreshAllBlocks()
                        searchBlock.restoreQuery(savedQuery)
                    }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    v.setBackgroundColor(0x00000000)
                    v.alpha = 1f
                    true
                }
                else -> true
            }
        }
    }

    private fun startDraggingBlock(blockRoot: View, blockType: BlockType) {
        blockRoot.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        blockRoot.alpha = 0.35f
        val clip = ClipData.newPlainText("neitl_block", blockType.id)
        blockRoot.startDragAndDrop(clip, View.DragShadowBuilder(blockRoot), blockType, 0)
    }

    private fun clearBlockRefs() {
        infoBlocks.clearViews()
        searchBlock.clearViews()
        favoritesBlock.clearViews()
        speedDialBlock.clearViews()
        notificationsBlock.clearViews()
        notesBlock.clearViews()
        calendarBlock.clearViews()
        widgetsBlock.clearViews()
    }

    private fun isGestureNavigationEnabled(): Boolean {
        return try {
            Settings.Secure.getInt(contentResolver, "navigation_mode", 0) == 2
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val REQ_CALENDAR = 102
        private const val REQ_WRITE_CALENDAR = 106
        private const val REQ_CALL_PHONE = 109
        private const val SYSTEM_TICK_MS = 20_000L
        private const val EXTRA_SURFACE_RECOVERY_STAGE = "com.neitl.EXTRA_SURFACE_RECOVERY_STAGE"
    }
}
