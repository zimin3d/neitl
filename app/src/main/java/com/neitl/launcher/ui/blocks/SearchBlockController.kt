package com.neitl.launcher.ui.blocks

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.neitl.launcher.R
import com.neitl.launcher.data.AppItem
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.ui.ThemeManager
import com.neitl.launcher.util.CalcEvaluator

class SearchBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val onAppLongClick: (AppItem) -> Unit
) {
    private var searchInput: EditText? = null
    private var searchClear: TextView? = null
    private var searchResultsContainer: LinearLayout? = null
    private var lastSearchMatches: List<AppItem> = emptyList()

    fun currentQuery(): String = searchInput?.text?.toString().orEmpty()

    fun restoreQuery(query: String) {
        if (query.isNotEmpty()) {
            searchInput?.setText(query)
            searchInput?.setSelection(query.length)
        }
    }

    fun clearFocus() {
        searchInput?.clearFocus()
    }

    fun clearIfActive(): Boolean {
        val input = searchInput ?: return false
        if (input.text.isNullOrEmpty()) return false
        input.setText("")
        ui.hideKeyboard(input)
        return true
    }

    fun refreshIfActive() {
        val q = currentQuery()
        if (q.isNotBlank()) updateResults(q)
    }

    fun clearViews() {
        searchInput = null
        searchClear = null
        searchResultsContainer = null
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.inputBg()
            minimumHeight = ui.dp(44)
            setPadding(ui.dp(10), ui.dp(2), ui.dp(6), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val prompt = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            text = "> "
            setTextColor(ui.color(R.color.text_muted))
            setOnLongClickListener {
                ui.onStartBlockDrag(root, BlockType.SEARCH)
                true
            }
        }

        searchInput = EditText(ctx).apply {
            background = null
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            hint = ctx.getString(R.string.search_hint)
            setTextColor(ui.color(R.color.text_primary))
            setHintTextColor(ui.color(R.color.text_muted))
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minimumHeight = ui.dp(40)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        searchClear = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 16f
            text = "×"
            contentDescription = "Очистить поиск"
            gravity = Gravity.CENTER
            minWidth = ui.dp(48)
            minHeight = ui.dp(48)
            background = ui.rowBg()
            setTextColor(ui.color(R.color.text_secondary))
            visibility = View.GONE
            setOnClickListener {
                searchInput?.setText("")
                ui.hideKeyboard(searchInput)
            }
        }

        bar.addView(prompt)
        bar.addView(searchInput)
        bar.addView(searchClear)

        searchResultsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, ui.dp(6), 0, 0)
        }

        searchInput?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                searchClear?.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                updateResults(q)
            }
        })

        searchInput?.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_SEARCH ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                val q = currentQuery()
                val calc = CalcEvaluator.evaluate(q)
                if (calc != null) {
                    ui.copyToClipboard(calc)
                } else {
                    lastSearchMatches.firstOrNull()?.let { app ->
                        searchInput?.setText("")
                        ui.hideKeyboard(searchInput)
                        appRepo.launch(app.packageName, prefs)
                    }
                }
                true
            } else false
        }

        root.addView(bar)
        root.addView(searchResultsContainer)
        return root
    }

    private fun updateResults(query: String) {
        val container = searchResultsContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            lastSearchMatches = emptyList()
            container.visibility = View.GONE
            return
        }

        val calcResult = CalcEvaluator.evaluate(trimmed)
        if (calcResult != null) {
            val calcRow = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 15f
                text = "= $calcResult   [копировать]"
                setTextColor(ui.color(R.color.accent_green))
                background = ui.chipBg()
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = ui.dp(4)
                layoutParams = lp
                setOnClickListener { ui.copyToClipboard(calcResult) }
            }
            container.addView(calcRow)
        }

        val matches = appRepo.search(trimmed, prefs, 6)
        lastSearchMatches = matches
        val showIcons = prefs.showIcons()
        matches.forEach { app ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ui.rowBg()
                setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
                setOnClickListener {
                    searchInput?.setText("")
                    ui.hideKeyboard(searchInput)
                    appRepo.launch(app.packageName, prefs)
                }
                setOnLongClickListener {
                    onAppLongClick(app)
                    true
                }
            }
            if (showIcons) {
                val icon = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply {
                        marginEnd = ui.dp(9)
                    }
                }
                appRepo.bindIcon(app.packageName, icon)
                row.addView(icon)
            }
            val label = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13.5f
                text = if (showIcons) app.label else "→ ${app.label}"
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ui.color(R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(label)
            container.addView(row)
        }

        container.visibility = if (container.childCount > 0) View.VISIBLE else View.GONE
        if (container.childCount > 0) {
            ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
        }
    }
}
