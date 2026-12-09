package com.neitl.launcher.ui.blocks

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.neitl.launcher.R
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.ui.ThemeManager
import com.neitl.launcher.ui.ThemePalette

class UiChrome(
    val activity: Activity,
    val prefs: Prefs,
    val themeProvider: () -> ThemePalette,
    val onStartBlockDrag: (View, BlockType) -> Unit
) {
    val theme: ThemePalette get() = themeProvider()

    fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    fun chipBg(): Drawable = ThemeManager.chipDrawable(theme, activity.resources.displayMetrics.density)

    fun inputBg(): Drawable = ThemeManager.inputDrawable(theme, activity.resources.displayMetrics.density)

    fun rowBg(): Drawable = ThemeManager.rowRippleDrawable(theme)

    fun color(resId: Int): Int {
        val t = theme
        return when (resId) {
            R.color.bg_black -> t.bg
            R.color.bg_surface -> t.surface
            R.color.bg_chip -> t.chip
            R.color.bg_chip_pressed -> t.pressed
            R.color.border_subtle -> t.border
            R.color.text_primary -> t.textPrimary
            R.color.text_secondary -> t.textSecondary
            R.color.text_muted -> t.textMuted
            R.color.accent_green -> t.accent
            R.color.accent_amber -> t.warn
            R.color.accent_red -> t.danger
            else -> ContextCompat.getColor(activity, resId)
        }
    }

    fun makeSectionHeaderPair(
        title: String,
        actionText: String?,
        onAction: (() -> Unit)?
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        val tv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            text = title
            setTextColor(color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(tv)
        if (actionText != null && onAction != null) {
            val act = TextView(activity).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = "[$actionText]"
                contentDescription = "$title — действие"
                gravity = Gravity.CENTER
                minWidth = dp(48)
                minHeight = dp(40)
                background = rowBg()
                isFocusable = true
                setTextColor(color(R.color.text_secondary))
                setOnClickListener { onAction() }
            }
            row.addView(act)
        }
        return row to tv
    }

    fun attachPressScale(view: View) {
        ThemeManager.attachPressScale(view)
    }

    fun makeIconChipButton(
        iconRes: Int,
        description: String,
        sizeDp: Int = 48,
        onClick: () -> Unit
    ): ImageButton {
        return ImageButton(activity).apply {
            setImageResource(iconRes)
            setColorFilter(theme.textPrimary)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = description
            background = chipBg()
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            attachPressScale(this)
            setOnClickListener { onClick() }
        }
    }

    fun makeInlineAction(label: String, description: String, onClick: () -> Unit): TextView {
        return TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(48)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setTextColor(color(R.color.text_primary))
            background = rowBg()
            setOnClickListener { onClick() }
        }
    }

    fun makeMutedLine(text: String): TextView {
        return TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            this.text = text
            setTextColor(color(R.color.text_muted))
            setPadding(0, dp(3), 0, dp(3))
        }
    }

    fun makeDivider(): View {
        return View(activity).apply {
            setBackgroundColor(color(R.color.border_subtle))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
    }

    fun bindCollapsibleDraggableHeader(
        titleView: TextView,
        blockRoot: View,
        bodyView: View,
        blockType: BlockType,
        titleSupplier: () -> String
    ) {
        val applyState = {
            val collapsed = prefs.isBlockCollapsed(blockType)
            bodyView.visibility = if (collapsed) View.GONE else View.VISIBLE
            titleView.text = "${if (collapsed) "▸" else "▾"} ${titleSupplier()}"
        }
        applyState()
        titleView.minHeight = dp(40)
        titleView.gravity = Gravity.CENTER_VERTICAL
        titleView.background = rowBg()
        titleView.setOnClickListener {
            prefs.toggleBlockCollapsed(blockType)
            applyState()
        }
        titleView.setOnLongClickListener {
            onStartBlockDrag(blockRoot, blockType)
            true
        }
    }

    fun copyToClipboard(value: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("calc", value))
        Toast.makeText(
            activity,
            "${activity.getString(R.string.copied_to_clipboard)}: $value",
            Toast.LENGTH_SHORT
        ).show()
    }

    fun hideKeyboard(view: View?) {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (view != null) {
            imm.hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
        }
    }
}
