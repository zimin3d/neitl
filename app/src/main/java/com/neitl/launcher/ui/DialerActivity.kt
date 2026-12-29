package com.neitl.launcher.ui

import android.app.Activity
import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neitl.launcher.R
import com.neitl.launcher.data.CallDirection
import com.neitl.launcher.data.CallLogEntry
import com.neitl.launcher.data.ContactEntry
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.provider.ContactsProvider
import com.neitl.launcher.util.PhoneUtils
import java.util.concurrent.Executors

class DialerActivity : Activity() {

    private enum class Tab { DIAL, CONTACTS, RECENTS }

    private lateinit var prefs: Prefs
    private lateinit var contactsProvider: ContactsProvider
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeTab: Tab = Tab.DIAL
    private val dialBuffer = StringBuilder()
    private var allContacts: List<ContactEntry> = emptyList()
    private var recentCalls: List<CallLogEntry> = emptyList()
    private var pendingCallNumber: String? = null
    private var callPermAskedOnce = false
    private var pendingWriteAction: (() -> Unit)? = null

    // Tab chrome
    private lateinit var rootLayout: LinearLayout
    private lateinit var defaultDialerBanner: TextView
    private lateinit var tabDialBtn: TextView
    private lateinit var tabContactsBtn: TextView
    private lateinit var tabRecentsBtn: TextView
    private lateinit var dialPane: View
    private lateinit var contactsPane: LinearLayout
    private lateinit var recentsPane: LinearLayout

    // Dial pane views
    private lateinit var dialDisplay: TextView
    private lateinit var dialMatchesContainer: LinearLayout

    // Contacts pane views
    private lateinit var contactsPermBtn: TextView
    private lateinit var contactsToolbarRow: LinearLayout
    private lateinit var contactsSearchBox: LinearLayout
    private lateinit var contactsAddBtn: TextView
    private lateinit var contactsSearchInput: EditText
    private lateinit var contactsSearchClear: TextView
    private lateinit var contactsCountView: TextView
    private lateinit var contactsEmptyView: TextView
    private lateinit var contactsRecycler: RecyclerView
    private lateinit var contactsAdapter: ContactsAdapter

    // Recents pane views
    private lateinit var recentsPermBtn: TextView
    private lateinit var recentsEmptyView: TextView
    private lateinit var recentsRecycler: RecyclerView
    private lateinit var recentsAdapter: RecentsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        prefs.applyOrientation(this)
        contactsProvider = ContactsProvider(this)
        theme = ThemeManager.palette(prefs.getThemeId())
        ThemeManager.applySystemBars(this, theme)

        if (savedInstanceState != null) {
            dialBuffer.append(savedInstanceState.getString(STATE_DIAL_BUFFER, ""))
            activeTab = Tab.entries.getOrElse(savedInstanceState.getInt(STATE_ACTIVE_TAB, 0)) { Tab.DIAL }
        }

        buildUi()
        ThemeManager.applyTypography(rootLayout, prefs.getFontScale(), prefs.isBoldText())
        setContentView(rootLayout)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            applyRootPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootLayout)

        handleDialIntent(intent)
        selectTab(activeTab)
        updateDialDisplay()
    }

    private fun applyRootPadding(barsLeft: Int, barsTop: Int, barsRight: Int, barsBottom: Int) {
        val cfg = resources.configuration
        val w = cfg.screenWidthDp
        val shortH = cfg.screenHeightDp < 460
        val hPad = when {
            w >= 640 && !shortH -> ((w - 640) / 2).coerceAtLeast(28)
            w <= 340 -> 12
            else -> 16
        }
        val vPad = if (shortH) 8 else 12
        rootLayout.setPadding(
            barsLeft + dp(hPad),
            barsTop + dp(vPad),
            barsRight + dp(hPad),
            barsBottom + dp(vPad)
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DIAL_BUFFER, dialBuffer.toString())
        outState.putInt(STATE_ACTIVE_TAB, activeTab.ordinal)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDialIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateDefaultDialerBanner()
        reloadDataAsync()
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
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_CONTACTS, REQ_CALL_LOG -> reloadDataAsync()
            REQ_WRITE_CONTACTS -> {
                val action = pendingWriteAction
                pendingWriteAction = null
                reloadDataAsync()
                if (contactsProvider.hasWriteContactsPermission()) {
                    action?.invoke()
                } else {
                    Toast.makeText(this, "Нет разрешения на изменение контактов", Toast.LENGTH_SHORT).show()
                }
            }
            REQ_CALL_PHONE -> {
                val number = pendingCallNumber
                pendingCallNumber = null
                if (!number.isNullOrEmpty()) {
                    if (granted) {
                        placeDirectCall(number)
                    } else {
                        openSystemDialer(number)
                    }
                }
            }
        }
    }

    private fun handleDialIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("tel", ignoreCase = true)) {
            val number = PhoneUtils.normalize(data.schemeSpecificPart.orEmpty())
            if (number.isNotEmpty()) {
                dialBuffer.clear()
                dialBuffer.append(number)
                updateDialDisplay()
                selectTab(Tab.DIAL)
            }
        }
    }

    private fun updateDefaultDialerBanner() {
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val isDefault = try {
            tm?.defaultDialerPackage == packageName
        } catch (_: Exception) {
            false
        }
        defaultDialerBanner.visibility = if (isDefault) View.VISIBLE else View.GONE
    }

    private fun restoreSystemDialer() {
        if (prefs.isBlockSystemSettingsEnabled()) {
            Toast.makeText(this, "Настройки телефона заблокированы", Toast.LENGTH_SHORT).show()
            return
        }
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val sysPkg = try {
            tm?.systemDialerPackage
        } catch (_: Exception) {
            null
        }
        if (!sysPkg.isNullOrEmpty() && sysPkg != packageName && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            try {
                @Suppress("DEPRECATION")
                val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                    putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, sysPkg)
                }
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun buildUi() {
        val cfg = resources.configuration
        val compactW = cfg.screenWidthDp <= 340
        val shortH = cfg.screenHeightDp < 460
        val wideLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE && cfg.screenWidthDp >= 520

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        // Apply immediate default padding so Android 8.1 never renders 0px edge-to-edge bleed
        applyRootPadding(0, 0, 0, 0)

        // Top header bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(if (shortH) 6 else 10))
        }
        val btnBack = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 11f else 12f
            text = "← НАЗАД"
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setTextColor(theme.textPrimary)
            background = chipBg()
            setPadding(dp(12), dp(6), dp(12), dp(6))
            ThemeManager.attachPressScale(this)
            setOnClickListener { finish() }
        }
        val headerTitle = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 11f else 12f
            letterSpacing = 0.08f
            gravity = Gravity.END
            text = "NEITL // ТЕЛЕФОН"
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(btnBack)
        topBar.addView(headerTitle)
        rootLayout.addView(topBar)

        // Recovery banner if Android still has NEITL as Default Phone App from an older build
        defaultDialerBanner = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "[!] NEITL выбран системным телефоном — нажмите, чтобы вернуть системную звонилку"
            setTextColor(theme.warn)
            background = chipBg()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            setOnClickListener { restoreSystemDialer() }
        }
        rootLayout.addView(defaultDialerBanner)

        // 3-tab bar
        val tabH = dp(if (shortH) 34 else 40)
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(if (shortH) 6 else 10)
            }
        }
        tabDialBtn = makeTabButton("НАБОР", tabH, addMargin = true) { selectTab(Tab.DIAL) }
        tabContactsBtn = makeTabButton("КОНТАКТЫ", tabH, addMargin = true) { selectTab(Tab.CONTACTS) }
        tabRecentsBtn = makeTabButton("ЖУРНАЛ", tabH, addMargin = false) { selectTab(Tab.RECENTS) }
        tabBar.addView(tabDialBtn)
        tabBar.addView(tabContactsBtn)
        tabBar.addView(tabRecentsBtn)
        rootLayout.addView(tabBar)

        rootLayout.addView(makeDivider())

        // Panes
        dialPane = buildDialPane(compactW, shortH, wideLandscape)
        contactsPane = buildContactsPane()
        recentsPane = buildRecentsPane()

        rootLayout.addView(dialPane)
        rootLayout.addView(contactsPane)
        rootLayout.addView(recentsPane)
    }

    private fun buildDialPane(compactW: Boolean, shortH: Boolean, wideLandscape: Boolean): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        // Shared components for both portrait and wide-landscape layouts
        dialMatchesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (wideLandscape) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                if (wideLandscape) 1f else 0f
            )
        }

        val displayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = inputBg()
            setPadding(dp(10), dp(if (shortH) 3 else 6), dp(4), dp(if (shortH) 3 else 6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(if (shortH) 6 else 10)
            }
        }

        dialDisplay = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = when {
                shortH -> 18f
                compactW -> 20f
                else -> 24f
            }
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            hint = "введите номер..."
            setTextColor(theme.textPrimary)
            setHintTextColor(theme.textMuted)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnBack = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 16f else 18f
            text = "⌫"
            contentDescription = "Удалить цифру (удерживайте для очистки)"
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(if (shortH) 36 else 44)
            background = rowBg()
            setTextColor(theme.textSecondary)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (dialBuffer.isNotEmpty()) {
                    dialBuffer.deleteCharAt(dialBuffer.length - 1)
                    updateDialDisplay()
                }
            }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                dialBuffer.clear()
                updateDialDisplay()
                true
            }
        }
        displayRow.addView(dialDisplay)
        displayRow.addView(btnBack)

        val keypadBox = buildKeypadGrid(compactW, shortH)
        val actionRow = buildDialActionRow(shortH)

        if (wideLandscape) {
            // 2-column layout for landscape / short screens (e.g. 854x384):
            // Left: display + live matches + [ПОЗВОНИТЬ]/[+ КОНТАКТ]; Right: 3x4 keypad
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            leftCol.addView(displayRow)
            leftCol.addView(dialMatchesContainer)
            leftCol.addView(actionRow)

            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            rightCol.addView(keypadBox)

            row.addView(leftCol)
            row.addView(rightCol)
            scroll.addView(row)
        } else {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(if (shortH) 4 else 8), 0, dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            col.addView(dialMatchesContainer)
            // Spacer pushes keypad to bottom on tall screens without clipping on short screens
            col.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            })
            col.addView(displayRow)
            col.addView(keypadBox)
            col.addView(actionRow)
            scroll.addView(col)
        }

        return scroll
    }

    private fun buildKeypadGrid(compactW: Boolean, shortH: Boolean): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val keypadRows = listOf(
            listOf("1" to "", "2" to "АБВГ", "3" to "ДЕЖЗ"),
            listOf("4" to "ИЙКЛ", "5" to "МНОП", "6" to "РСТУ"),
            listOf("7" to "ФХЦЧ", "8" to "ШЩЪЫ", "9" to "ЬЭЮЯ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        val keyHeight = dp(
            when {
                shortH -> 40
                compactW -> 46
                else -> 54
            }
        )
        val rowGap = dp(if (shortH) 4 else 6)

        keypadRows.forEachIndexed { rIdx, rowKeys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rIdx < keypadRows.lastIndex) bottomMargin = rowGap
                }
            }
            rowKeys.forEachIndexed { cIdx, (digit, sub) ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = chipBg()
                    layoutParams = LinearLayout.LayoutParams(0, keyHeight, 1f).apply {
                        if (cIdx < 2) marginEnd = rowGap
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (dialBuffer.length < 24) {
                            dialBuffer.append(digit)
                            updateDialDisplay()
                        }
                    }
                    if (digit == "0") {
                        setOnLongClickListener {
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            if (dialBuffer.length < 24) {
                                dialBuffer.append("+")
                                updateDialDisplay()
                            }
                            true
                        }
                    }
                    ThemeManager.attachPressScale(this)
                }
                val mainTv = TextView(this).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = when {
                        shortH -> 16f
                        compactW -> 18f
                        else -> 20f
                    }
                    text = digit
                    setTextColor(theme.textPrimary)
                    includeFontPadding = false
                }
                cell.addView(mainTv)
                if (sub.isNotEmpty() && !shortH) {
                    val subTv = TextView(this).apply {
                        typeface = Typeface.MONOSPACE
                        textSize = 9.5f
                        text = sub
                        setTextColor(theme.textMuted)
                        includeFontPadding = false
                    }
                    cell.addView(subTv)
                }
                row.addView(cell)
            }
            box.addView(row)
        }
        return box
    }

    private fun buildDialActionRow(shortH: Boolean): LinearLayout {
        val btnH = dp(if (shortH) 40 else 48)
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(if (shortH) 6 else 10)
            }
        }

        val btnCall = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 12f else 13f
            text = "[ПОЗВОНИТЬ]"
            gravity = Gravity.CENTER
            minHeight = btnH
            background = chipBg()
            setTextColor(theme.accent)
            layoutParams = LinearLayout.LayoutParams(0, btnH, 1.35f).apply {
                marginEnd = dp(6)
            }
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                val number = dialBuffer.toString().trim()
                if (number.isEmpty()) {
                    val last = recentCalls.firstOrNull()?.number.orEmpty()
                    if (last.isNotEmpty()) {
                        dialBuffer.append(PhoneUtils.normalize(last))
                        updateDialDisplay()
                    } else {
                        Toast.makeText(this@DialerActivity, "Введите номер", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    initiateCall(number)
                }
            }
        }

        val btnAddContact = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (shortH) 11f else 12f
            text = "[+ КОНТАКТ]"
            gravity = Gravity.CENTER
            minHeight = btnH
            background = chipBg()
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, btnH, 1f)
            ThemeManager.attachPressScale(this)
            setOnClickListener {
                showAddContactDialog(prefillNumber = dialBuffer.toString().trim())
            }
        }

        actionRow.addView(btnCall)
        actionRow.addView(btnAddContact)
        return actionRow
    }

    private fun buildContactsPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(0, dp(8), 0, 0)
        }

        contactsPermBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = "[→ разрешить доступ к контактам]"
            setTextColor(theme.warn)
            background = chipBg()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            visibility = View.GONE
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@DialerActivity,
                    arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
                    REQ_CONTACTS
                )
            }
        }
        pane.addView(contactsPermBtn)

        contactsToolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }

        contactsSearchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = inputBg()
            minimumHeight = dp(44)
            setPadding(dp(10), dp(2), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val prompt = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = "> "
            setTextColor(theme.textMuted)
        }
        contactsSearchInput = EditText(this).apply {
            background = null
            typeface = Typeface.MONOSPACE
            textSize = 13f
            hint = "поиск по имени или номеру..."
            setTextColor(theme.textPrimary)
            setHintTextColor(theme.textMuted)
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    contactsSearchClear.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    refreshContactsList()
                }
            })
        }
        contactsSearchClear = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 16f
            text = "×"
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(42)
            background = rowBg()
            setTextColor(theme.textSecondary)
            visibility = View.GONE
            setOnClickListener { contactsSearchInput.setText("") }
        }
        contactsCountView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(theme.textMuted)
            setPadding(dp(4), 0, dp(6), 0)
        }
        contactsSearchBox.addView(prompt)
        contactsSearchBox.addView(contactsSearchInput)
        contactsSearchBox.addView(contactsSearchClear)
        contactsSearchBox.addView(contactsCountView)

        val compactW = resources.configuration.screenWidthDp <= 360
        contactsAddBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compactW) 13f else 11.5f
            text = if (compactW) "[+]" else "[+ КОНТАКТ]"
            contentDescription = "Добавить контакт"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(44)
            setPadding(dp(10), 0, dp(10), 0)
            background = chipBg()
            setTextColor(theme.accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
            }
            ThemeManager.attachPressScale(this)
            setOnClickListener { showAddContactDialog() }
        }

        contactsToolbarRow.addView(contactsSearchBox)
        contactsToolbarRow.addView(contactsAddBtn)
        pane.addView(contactsToolbarRow)

        contactsEmptyView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "контакты не найдены"
            setTextColor(theme.textMuted)
            setPadding(0, dp(8), 0, dp(8))
            visibility = View.GONE
        }
        pane.addView(contactsEmptyView)

        contactsAdapter = ContactsAdapter { contact -> showContactActions(contact) }
        contactsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@DialerActivity)
            adapter = contactsAdapter
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        pane.addView(contactsRecycler)

        return pane
    }

    private fun buildRecentsPane(): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(0, dp(8), 0, 0)
        }

        recentsPermBtn = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12.5f
            text = "[→ разрешить доступ к журналу звонков]"
            setTextColor(theme.warn)
            background = chipBg()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            visibility = View.GONE
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@DialerActivity,
                    arrayOf(Manifest.permission.READ_CALL_LOG),
                    REQ_CALL_LOG
                )
            }
        }
        pane.addView(recentsPermBtn)

        recentsEmptyView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "журнал звонков пуст"
            setTextColor(theme.textMuted)
            setPadding(0, dp(8), 0, dp(8))
            visibility = View.GONE
        }
        pane.addView(recentsEmptyView)

        recentsAdapter = RecentsAdapter { entry -> showCallLogActions(entry) }
        recentsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@DialerActivity)
            adapter = recentsAdapter
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        pane.addView(recentsRecycler)

        return pane
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        dialPane.visibility = if (tab == Tab.DIAL) View.VISIBLE else View.GONE
        contactsPane.visibility = if (tab == Tab.CONTACTS) View.VISIBLE else View.GONE
        recentsPane.visibility = if (tab == Tab.RECENTS) View.VISIBLE else View.GONE

        styleTab(tabDialBtn, "НАБОР", tab == Tab.DIAL)
        styleTab(tabContactsBtn, "КОНТАКТЫ", tab == Tab.CONTACTS)
        styleTab(tabRecentsBtn, "ЖУРНАЛ", tab == Tab.RECENTS)
    }

    private fun styleTab(btn: TextView, label: String, selected: Boolean) {
        btn.text = if (selected) "[$label]" else label
        btn.setTextColor(if (selected) theme.accent else theme.textSecondary)
    }

    private fun makeTabButton(label: String, heightPx: Int, addMargin: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = label
            gravity = Gravity.CENTER
            minHeight = heightPx
            background = chipBg()
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                if (addMargin) marginEnd = dp(6)
            }
            ThemeManager.attachPressScale(this)
            setOnClickListener { onClick() }
        }
    }

    private fun reloadDataAsync() {
        val hasContacts = contactsProvider.hasContactsPermission()
        val hasCalls = contactsProvider.hasCallLogPermission()

        contactsPermBtn.visibility = if (hasContacts) View.GONE else View.VISIBLE
        contactsToolbarRow.visibility = if (hasContacts) View.VISIBLE else View.GONE
        contactsRecycler.visibility = if (hasContacts) View.VISIBLE else View.GONE
        if (!hasContacts) contactsEmptyView.visibility = View.GONE

        recentsPermBtn.visibility = if (hasCalls) View.GONE else View.VISIBLE
        recentsRecycler.visibility = if (hasCalls) View.VISIBLE else View.GONE
        if (!hasCalls) recentsEmptyView.visibility = View.GONE

        if (bgExecutor.isShutdown) return
        try {
            bgExecutor.execute {
                val contacts = if (hasContacts) contactsProvider.loadContacts() else emptyList()
                val calls = if (hasCalls) contactsProvider.loadRecentCalls() else emptyList()
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    allContacts = contacts
                    recentCalls = calls
                    refreshContactsList()
                    updateDialDisplay()
                    if (hasCalls) {
                        recentsAdapter.submit(calls)
                        recentsEmptyView.visibility = if (calls.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun updateDialDisplay() {
        val raw = dialBuffer.toString()
        dialDisplay.text = if (raw.isEmpty()) "" else PhoneUtils.formatNumber(raw)

        dialMatchesContainer.removeAllViews()
        if (raw.isEmpty() || allContacts.isEmpty()) return

        val maxMatches = if (resources.configuration.screenHeightDp < 460) 2 else 3
        val matches = PhoneUtils.filterContacts(allContacts, raw, limit = maxMatches)
        matches.forEach { c ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg()
                setPadding(dp(4), dp(5), dp(4), dp(5))
                setOnClickListener {
                    dialBuffer.clear()
                    dialBuffer.append(c.normalizedNumber)
                    updateDialDisplay()
                }
                setOnLongClickListener {
                    initiateCall(c.normalizedNumber)
                    true
                }
            }
            val nameTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                text = if (c.starred) "★ ${c.name}" else c.name
                setTextColor(theme.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val numTv = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                text = PhoneUtils.formatNumber(c.normalizedNumber)
                setTextColor(theme.textMuted)
                setPadding(dp(6), 0, 0, 0)
            }
            val callChip = TextView(this).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "[↗]"
                setTextColor(theme.accent)
                setPadding(dp(6), dp(2), dp(2), dp(2))
                setOnClickListener { initiateCall(c.normalizedNumber) }
            }
            row.addView(nameTv)
            row.addView(numTv)
            row.addView(callChip)
            dialMatchesContainer.addView(row)
        }
    }

    private fun refreshContactsList() {
        if (!contactsProvider.hasContactsPermission()) return
        val query = contactsSearchInput.text?.toString().orEmpty()
        val filtered = PhoneUtils.filterContacts(allContacts, query, limit = 500)
        contactsCountView.text = filtered.size.toString()
        contactsAdapter.submit(filtered)
        contactsEmptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showContactActions(contact: ContactEntry) {
        val starLabel = if (contact.starred) "Убрать из избранного" else "В избранное ★"
        val options = arrayOf(
            "Позвонить",
            "В набор",
            "SMS",
            "Копировать номер",
            "Редактировать",
            starLabel,
            "Удалить контакт"
        )
        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle("${contact.name} (${PhoneUtils.formatNumber(contact.normalizedNumber)})")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> initiateCall(contact.normalizedNumber)
                    1 -> putInDialer(contact.normalizedNumber)
                    2 -> openSms(contact.normalizedNumber)
                    3 -> copyNumber(contact.normalizedNumber)
                    4 -> showEditContactDialog(contact)
                    5 -> toggleContactStar(contact)
                    6 -> confirmDeleteContact(contact)
                }
            }
            .show()
    }

    private fun showCallLogActions(entry: CallLogEntry) {
        val display = entry.cachedName.ifEmpty { PhoneUtils.formatNumber(entry.number) }
        val options = arrayOf(
            "Позвонить",
            "В набор",
            "SMS",
            "Сохранить в контакты",
            "Копировать номер"
        )
        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle(display)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> initiateCall(entry.number)
                    1 -> putInDialer(entry.number)
                    2 -> openSms(entry.number)
                    3 -> showAddContactDialog(
                        prefillNumber = entry.number,
                        prefillName = entry.cachedName
                    )
                    4 -> copyNumber(entry.number)
                }
            }
            .show()
    }

    private fun ensureWriteContactsPermission(onGranted: () -> Unit) {
        if (contactsProvider.hasWriteContactsPermission()) {
            onGranted()
            return
        }
        pendingWriteAction = onGranted
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
            REQ_WRITE_CONTACTS
        )
    }

    private fun showAddContactDialog(prefillNumber: String = "", prefillName: String = "") {
        ensureWriteContactsPermission {
            showContactEditorDialog(
                title = "Новый контакт",
                initialName = prefillName,
                initialNumber = prefillNumber,
                positiveLabel = "Сохранить"
            ) { name, phone ->
                if (bgExecutor.isShutdown) return@showContactEditorDialog
                bgExecutor.execute {
                    val ok = contactsProvider.addContact(name, phone)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (ok) {
                            Toast.makeText(this, "Контакт сохранён", Toast.LENGTH_SHORT).show()
                            reloadDataAsync()
                        } else {
                            Toast.makeText(this, "Не удалось сохранить контакт", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun showEditContactDialog(contact: ContactEntry) {
        ensureWriteContactsPermission {
            showContactEditorDialog(
                title = "Редактировать контакт",
                initialName = contact.name,
                initialNumber = contact.number.ifBlank { contact.normalizedNumber },
                positiveLabel = "Сохранить"
            ) { newName, newPhone ->
                if (bgExecutor.isShutdown) return@showContactEditorDialog
                bgExecutor.execute {
                    val ok = contactsProvider.updateContact(contact.id, contact.number, newName, newPhone)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (ok) {
                            Toast.makeText(this, "Контакт обновлён", Toast.LENGTH_SHORT).show()
                            reloadDataAsync()
                        } else {
                            Toast.makeText(this, "Не удалось обновить контакт", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun showContactEditorDialog(
        title: String,
        initialName: String,
        initialNumber: String,
        positiveLabel: String,
        onSave: (name: String, phone: String) -> Unit
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val nameInput = EditText(this).apply {
            hint = "Имя"
            setText(initialName)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        }
        val phoneInput = EditText(this).apply {
            hint = "Номер телефона"
            setText(initialNumber)
            inputType = InputType.TYPE_CLASS_PHONE
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        }
        container.addView(nameInput)
        container.addView(phoneInput)

        AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
            .setTitle(title)
            .setView(container)
            .setPositiveButton(positiveLabel) { _, _ ->
                val name = nameInput.text?.toString()?.trim().orEmpty()
                val phone = phoneInput.text?.toString()?.trim().orEmpty()
                when {
                    name.isEmpty() -> Toast.makeText(this, "Введите имя", Toast.LENGTH_SHORT).show()
                    phone.isEmpty() -> Toast.makeText(this, "Введите номер", Toast.LENGTH_SHORT).show()
                    else -> onSave(name, phone)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun toggleContactStar(contact: ContactEntry) {
        ensureWriteContactsPermission {
            if (bgExecutor.isShutdown) return@ensureWriteContactsPermission
            val nextStar = !contact.starred
            bgExecutor.execute {
                val ok = contactsProvider.setStarred(contact.id, nextStar)
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (ok) {
                        reloadDataAsync()
                    } else {
                        Toast.makeText(this, "Не удалось обновить избранное", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun confirmDeleteContact(contact: ContactEntry) {
        ensureWriteContactsPermission {
            AlertDialog.Builder(this, ThemeManager.dialogTheme(theme))
                .setTitle("Удалить контакт?")
                .setMessage("${contact.name} (${PhoneUtils.formatNumber(contact.normalizedNumber)})")
                .setPositiveButton("Удалить") { _, _ ->
                    if (bgExecutor.isShutdown) return@setPositiveButton
                    bgExecutor.execute {
                        val ok = contactsProvider.deleteContact(contact.id)
                        mainHandler.post {
                            if (isFinishing || isDestroyed) return@post
                            if (ok) {
                                Toast.makeText(this, "Контакт удалён", Toast.LENGTH_SHORT).show()
                                reloadDataAsync()
                            } else {
                                Toast.makeText(this, "Не удалось удалить контакт", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    private fun putInDialer(number: String) {
        dialBuffer.clear()
        dialBuffer.append(PhoneUtils.normalize(number))
        updateDialDisplay()
        selectTab(Tab.DIAL)
    }

    private fun initiateCall(number: String) {
        val clean = PhoneUtils.normalize(number)
        if (clean.isEmpty()) return
        if (contactsProvider.hasCallPhonePermission()) {
            placeDirectCall(clean)
        } else if (!callPermAskedOnce) {
            callPermAskedOnce = true
            pendingCallNumber = clean
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CALL_PHONE),
                REQ_CALL_PHONE
            )
        } else {
            openSystemDialer(clean)
        }
    }

    private fun placeDirectCall(number: String) {
        val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
        try {
            startActivity(intent)
        } catch (_: SecurityException) {
            openSystemDialer(number)
        } catch (_: Exception) {
            openSystemDialer(number)
        }
    }

    private fun openSystemDialer(number: String) {
        val uri = Uri.fromParts("tel", number, null)
        val intent = Intent(Intent.ACTION_DIAL, uri)
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val sysPkg = try {
            tm?.systemDialerPackage?.takeIf { it.isNotBlank() && it != packageName }
        } catch (_: Exception) {
            null
        }
        val otherPkg = sysPkg ?: packageManager.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo?.packageName != null && it.activityInfo.packageName != packageName }
            ?.activityInfo?.packageName

        if (otherPkg != null) {
            intent.setPackage(otherPkg)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть системную звонилку", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSms(number: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", PhoneUtils.normalize(number), null))
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Не найдено приложение SMS", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyNumber(number: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("phone", number))
        Toast.makeText(this, "${getString(R.string.copied_to_clipboard)}: $number", Toast.LENGTH_SHORT).show()
    }

    private fun makeDivider(): View = View(this).apply {
        setBackgroundColor(theme.border)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun chipBg() = ThemeManager.chipDrawable(theme, resources.displayMetrics.density)
    private fun inputBg() = ThemeManager.inputDrawable(theme, resources.displayMetrics.density)
    private fun rowBg() = ThemeManager.rowRippleDrawable(theme)

    private inner class ContactsAdapter(
        private val onClick: (ContactEntry) -> Unit
    ) : RecyclerView.Adapter<ContactsAdapter.VH>() {

        private var items: List<ContactEntry> = emptyList()

        fun submit(list: List<ContactEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                background = rowBg()
                setPadding(dp(4), dp(9), dp(4), dp(9))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val top = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val star = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "★ "
                setTextColor(theme.accent)
            }
            val name = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            top.addView(star)
            top.addView(name)

            val number = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.textMuted)
            }
            row.addView(top)
            row.addView(number)
            return VH(row, star, name, number)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.star.visibility = if (item.starred) View.VISIBLE else View.GONE
            holder.name.text = item.name
            holder.number.text = PhoneUtils.formatNumber(item.normalizedNumber)
            holder.itemView.setOnClickListener { onClick(item) }
            ThemeManager.applyTypography(holder.itemView, prefs.getFontScale(), prefs.isBoldText())
        }

        override fun getItemCount(): Int = items.size

        inner class VH(
            view: View,
            val star: TextView,
            val name: TextView,
            val number: TextView
        ) : RecyclerView.ViewHolder(view)
    }

    private inner class RecentsAdapter(
        private val onClick: (CallLogEntry) -> Unit
    ) : RecyclerView.Adapter<RecentsAdapter.VH>() {

        private var items: List<CallLogEntry> = emptyList()

        fun submit(list: List<CallLogEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg()
                setPadding(dp(4), dp(9), dp(4), dp(9))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val glyph = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 15f
                gravity = Gravity.CENTER
                minWidth = dp(28)
            }
            val body = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val primary = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.textPrimary)
            }
            val meta = TextView(parent.context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.textMuted)
            }
            body.addView(primary)
            body.addView(meta)
            row.addView(glyph)
            row.addView(body)
            return VH(row, glyph, primary, meta)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val (symbol, glyphColor) = when (item.direction) {
                CallDirection.INCOMING -> "↙" to theme.accent
                CallDirection.OUTGOING -> "↗" to theme.textSecondary
                CallDirection.MISSED -> "✕" to theme.danger
                CallDirection.OTHER -> "·" to theme.textMuted
            }
            holder.glyph.text = symbol
            holder.glyph.setTextColor(glyphColor)

            val formattedNum = PhoneUtils.formatNumber(item.number)
            holder.primary.text = item.cachedName.ifEmpty { formattedNum.ifEmpty { "Скрытый номер" } }
            val relTime = PhoneUtils.formatRelativeTime(item.timestampMillis, System.currentTimeMillis())
            val durText = if (item.direction == CallDirection.MISSED && item.durationSec == 0L) {
                "пропущен"
            } else {
                PhoneUtils.formatDuration(item.durationSec)
            }
            val subPrefix = if (item.cachedName.isNotEmpty() && formattedNum.isNotEmpty()) "$formattedNum · " else ""
            holder.meta.text = "$subPrefix$relTime · $durText"
            holder.itemView.setOnClickListener { onClick(item) }
            ThemeManager.applyTypography(holder.itemView, prefs.getFontScale(), prefs.isBoldText())
        }

        override fun getItemCount(): Int = items.size

        inner class VH(
            view: View,
            val glyph: TextView,
            val primary: TextView,
            val meta: TextView
        ) : RecyclerView.ViewHolder(view)
    }

    companion object {
        private const val REQ_CONTACTS = 201
        private const val REQ_CALL_LOG = 202
        private const val REQ_CALL_PHONE = 203
        private const val REQ_WRITE_CONTACTS = 204
        private const val STATE_DIAL_BUFFER = "dial_buffer"
        private const val STATE_ACTIVE_TAB = "active_tab"
    }
}
