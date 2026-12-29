package com.neitl.launcher.ui.blocks

import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.neitl.launcher.R
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.NoteItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.ui.ThemeManager

class NotesBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs
) {
    private var notesContainer: LinearLayout? = null

    fun clearViews() {
        notesContainer = null
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val (hdr, hdrTitle) = ui.makeSectionHeaderPair(ctx.getString(R.string.section_notes), null, null)
        root.addView(hdr)

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        notesContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(notesContainer)

        val addRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(6), 0, 0)
        }

        val input = EditText(ctx).apply {
            background = null
            typeface = Typeface.MONOSPACE
            textSize = 13f
            hint = "+ ${ctx.getString(R.string.note_hint)}"
            setTextColor(ui.color(R.color.text_primary))
            setHintTextColor(ui.color(R.color.text_muted))
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = InputType.TYPE_CLASS_TEXT
            minimumHeight = ui.dp(44)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val addNote = {
            val txt = input.text?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                val updated = prefs.getNotes().toMutableList()
                updated.add(0, NoteItem(id = System.currentTimeMillis(), text = txt, done = false))
                prefs.saveNotes(updated)
                input.setText("")
                ui.hideKeyboard(input)
                update()
            }
        }

        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                addNote()
                true
            } else false
        }

        val addBtn = ui.makeInlineAction("[+]", "Добавить заметку") { addNote() }
        addRow.addView(input)
        addRow.addView(addBtn)
        body.addView(addRow)
        root.addView(body)

        ui.bindCollapsibleDraggableHeader(hdrTitle, root, body, BlockType.NOTES) {
            ctx.getString(R.string.section_notes)
        }
        return root
    }

    fun update() {
        val container = notesContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()
        val notes = prefs.getNotes()
        if (notes.isEmpty()) {
            container.addView(ui.makeMutedLine(ctx.getString(R.string.no_notes)))
            ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
            return
        }

        notes.forEach { note ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ui.rowBg()
                setPadding(0, ui.dp(5), 0, ui.dp(5))
            }

            val textView = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 13f
                text = if (note.done) "[x] ${note.text}" else "[ ] ${note.text}"
                setTextColor(ui.color(if (note.done) R.color.text_muted else R.color.text_primary))
                paintFlags = if (note.done) {
                    paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    val updated = prefs.getNotes().map {
                        if (it.id == note.id) it.copy(done = !it.done) else it
                    }
                    prefs.saveNotes(updated)
                    update()
                }
            }

            val del = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
                text = "×"
                contentDescription = "Удалить заметку"
                gravity = Gravity.CENTER
                minWidth = ui.dp(48)
                minHeight = ui.dp(48)
                background = ui.rowBg()
                setTextColor(ui.color(R.color.text_muted))
                setOnClickListener {
                    val updated = prefs.getNotes().filterNot { it.id == note.id }
                    prefs.saveNotes(updated)
                    update()
                }
            }

            row.addView(textView)
            row.addView(del)
            container.addView(row)
        }
        ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
    }
}
