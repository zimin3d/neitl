package com.neitl.launcher.ui.blocks

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.neitl.launcher.R
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.data.SpeedDialEntry
import com.neitl.launcher.provider.ContactsProvider
import com.neitl.launcher.ui.MasterPasswordDialog
import com.neitl.launcher.ui.ThemeManager
import com.neitl.launcher.util.PhoneUtils
import java.util.concurrent.ExecutorService

class SpeedDialBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs,
    private val bgExecutor: ExecutorService,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val reqCallPhoneCode: Int = 109
) {
    private var rootView: LinearLayout? = null
    private var container: LinearLayout? = null
    private var pendingCallNumber: String? = null
    private var callPermAskedOnce = false

    fun onCallPhonePermissionResult(granted: Boolean) {
        val number = pendingCallNumber
        pendingCallNumber = null
        if (!number.isNullOrEmpty()) {
            if (granted) {
                placeCall(number, direct = true)
            } else {
                placeCall(number, direct = false)
            }
        }
    }

    fun clearViews() {
        rootView = null
        container = null
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }
        rootView = root

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(6))
        }

        val title = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            text = "БЫСТРЫЙ ЗВОНОК"
            setTextColor(ui.color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnAdd = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = "[+]"
            contentDescription = "Добавить быстрый контакт"
            gravity = Gravity.CENTER
            minWidth = ui.dp(44)
            minHeight = ui.dp(44)
            background = ui.rowBg()
            isFocusable = true
            setTextColor(ui.color(R.color.text_secondary))
            setOnClickListener {
                MasterPasswordDialog.requireAuth(ctx, prefs, "Быстрый звонок") {
                    showAddSpeedDialChooser()
                }
            }
        }

        header.addView(title)
        header.addView(btnAdd)
        root.addView(header)

        val listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        container = listContainer
        root.addView(listContainer)

        ui.bindCollapsibleDraggableHeader(title, root, listContainer, BlockType.SPEED_DIAL) {
            "БЫСТРЫЙ ЗВОНОК"
        }

        update()
        return root
    }

    fun update() {
        val root = rootView ?: return
        val box = container ?: return
        val ctx = ui.activity
        val items = prefs.getSpeedDialContacts()
        val hasTelephony = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

        if (!hasTelephony && items.isEmpty()) {
            root.visibility = View.GONE
            return
        }
        root.visibility = View.VISIBLE
        box.removeAllViews()

        if (items.isEmpty()) {
            val emptyBtn = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 12f
                text = "[+ добавить быстрый контакт: Мама, Папа...]"
                setTextColor(ui.color(R.color.text_muted))
                background = ui.rowBg()
                minHeight = ui.dp(44)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
                setOnClickListener {
                    MasterPasswordDialog.requireAuth(ctx, prefs, "Быстрый звонок") {
                        showAddSpeedDialChooser()
                    }
                }
            }
            box.addView(emptyBtn)
            ThemeManager.applyTypography(box, prefs.getFontScale(), prefs.isBoldText())
            return
        }

        val cols = 2
        val gap = ui.dp(8)
        items.chunked(cols).forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = gap
                }
            }
            rowItems.forEachIndexed { colIdx, entry ->
                val tile = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.chipBg()
                    isFocusable = true
                    minimumHeight = ui.dp(54)
                    setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx < cols - 1) marginEnd = gap
                    }
                    ThemeManager.attachPressScale(this)
                    setOnClickListener { callEntry(entry) }
                    setOnLongClickListener {
                        MasterPasswordDialog.requireAuth(ctx, prefs, "Быстрый звонок") {
                            showEntryActions(entry)
                        }
                        true
                    }
                }
                val nameTv = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 14f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    text = "☎ ${entry.name}"
                    setTextColor(ui.theme.accent)
                }
                val numTv = TextView(ctx).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    text = PhoneUtils.formatNumber(entry.number)
                    setTextColor(ui.theme.textMuted)
                }
                tile.addView(nameTv)
                tile.addView(numTv)
                row.addView(tile)
            }
            if (rowItems.size < cols) {
                row.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, (cols - rowItems.size).toFloat())
                })
            }
            box.addView(row)
        }
        ThemeManager.applyTypography(box, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun callEntry(entry: SpeedDialEntry) {
        val ctx = ui.activity
        val clean = PhoneUtils.normalize(entry.number)
        if (clean.isEmpty()) return
        val canCall = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (canCall) {
            placeCall(clean, direct = true)
        } else if (!callPermAskedOnce) {
            callPermAskedOnce = true
            pendingCallNumber = clean
            ActivityCompat.requestPermissions(ctx, arrayOf(Manifest.permission.CALL_PHONE), reqCallPhoneCode)
        } else {
            placeCall(clean, direct = false)
        }
    }

    private fun placeCall(cleanNumber: String, direct: Boolean) {
        val ctx = ui.activity
        val action = if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.fromParts("tel", cleanNumber, null)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(intent)
        } catch (_: Exception) {
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", cleanNumber, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                Toast.makeText(ctx, "Не удалось начать звонок", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showEntryActions(entry: SpeedDialEntry) {
        val ctx = ui.activity
        val options = arrayOf("Позвонить", "Изменить", "Удалить")
        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("${entry.name} (${PhoneUtils.formatNumber(entry.number)})")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> callEntry(entry)
                    1 -> showManualEntryDialog(editing = entry)
                    2 -> {
                        val updated = prefs.getSpeedDialContacts().filterNot { it.id == entry.id }
                        prefs.saveSpeedDialContacts(updated)
                        update()
                    }
                }
            }
            .show()
    }

    private fun showAddSpeedDialChooser() {
        val ctx = ui.activity
        val current = prefs.getSpeedDialContacts()
        if (current.size >= Prefs.MAX_SPEED_DIAL) {
            Toast.makeText(ctx, "Максимум ${Prefs.MAX_SPEED_DIAL} быстрых контактов", Toast.LENGTH_SHORT).show()
            return
        }
        val contactsProvider = ContactsProvider(ctx)
        if (!contactsProvider.hasContactsPermission()) {
            showManualEntryDialog(editing = null)
            return
        }
        val options = arrayOf("Выбрать из контактов", "Ввести вручную")
        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle("Добавить быстрый контакт")
            .setItems(options) { _, which ->
                if (which == 0) {
                    showContactsPicker(contactsProvider)
                } else {
                    showManualEntryDialog(editing = null)
                }
            }
            .show()
    }

    private fun showContactsPicker(contactsProvider: ContactsProvider) {
        val ctx = ui.activity
        if (bgExecutor.isShutdown) return
        bgExecutor.execute {
            val contacts = contactsProvider.loadContacts(limit = 300)
            mainHandler.post {
                if (ctx.isFinishing || ctx.isDestroyed) return@post
                if (contacts.isEmpty()) {
                    showManualEntryDialog(editing = null)
                    return@post
                }
                val labels = contacts.map { c ->
                    "${c.name} (${PhoneUtils.formatNumber(c.normalizedNumber)})"
                }.toTypedArray()
                AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
                    .setTitle("Выбрать контакт")
                    .setItems(labels) { _, which ->
                        val picked = contacts[which]
                        showManualEntryDialog(
                            editing = null,
                            prefillName = picked.name,
                            prefillNumber = picked.normalizedNumber
                        )
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
    }

    private fun showManualEntryDialog(
        editing: SpeedDialEntry?,
        prefillName: String = "",
        prefillNumber: String = ""
    ) {
        val ctx = ui.activity
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(4))
        }
        val nameInput = EditText(ctx).apply {
            hint = "Имя (например, Мама)"
            setText(editing?.name ?: prefillName)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        }
        val phoneInput = EditText(ctx).apply {
            hint = "Номер телефона"
            setText(editing?.number ?: prefillNumber)
            inputType = InputType.TYPE_CLASS_PHONE
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
        }
        box.addView(nameInput)
        box.addView(phoneInput)

        AlertDialog.Builder(ctx, ThemeManager.dialogTheme(ui.theme))
            .setTitle(if (editing == null) "Новый быстрый контакт" else "Изменить контакт")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val name = nameInput.text?.toString()?.trim().orEmpty()
                val phone = phoneInput.text?.toString()?.trim().orEmpty()
                if (name.isEmpty() || phone.isEmpty()) {
                    Toast.makeText(ctx, "Введите имя и номер", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val list = prefs.getSpeedDialContacts().toMutableList()
                if (editing == null) {
                    list.add(SpeedDialEntry(System.currentTimeMillis(), name, phone))
                } else {
                    val idx = list.indexOfFirst { it.id == editing.id }
                    if (idx >= 0) {
                        list[idx] = editing.copy(name = name, number = phone)
                    }
                }
                prefs.saveSpeedDialContacts(list)
                update()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
