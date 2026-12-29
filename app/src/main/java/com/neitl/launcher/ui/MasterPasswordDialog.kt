package com.neitl.launcher.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.neitl.launcher.data.Prefs
import java.util.concurrent.Executors

object MasterPasswordDialog {

    private val cryptoExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun requireAuth(
        activity: Activity,
        prefs: Prefs,
        title: String = "Мастер-пароль",
        onCancelled: (() -> Unit)? = null,
        onAuthorized: () -> Unit
    ) {
        if (!prefs.hasMasterPassword()) {
            onAuthorized()
            return
        }
        val rem = prefs.getMasterLockoutRemainingSeconds()
        if (rem > 0) {
            Toast.makeText(activity, "Слишком много попыток. Подождите $rem с", Toast.LENGTH_SHORT).show()
            onCancelled?.invoke()
            return
        }

        val density = activity.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()

        val input = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Введите мастер-пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setPadding(padH, padV, padH, padV)
        }

        var submitted = false
        val dialog = AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
            .setTitle(title)
            .setView(input)
            .setCancelable(true)
            .setOnCancelListener {
                if (!submitted) onCancelled?.invoke()
            }
            .setPositiveButton("Войти", null)
            .setNegativeButton("Отмена") { _, _ ->
                submitted = true
                onCancelled?.invoke()
            }
            .create()

        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }

        val verify = {
            if (!submitted) {
                submitted = true
                val candidate = input.text?.toString().orEmpty()
                val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                positiveBtn?.isEnabled = false
                input.isEnabled = false
                cryptoExecutor.execute {
                    val ok = prefs.verifyMasterPassword(candidate)
                    val lockSec = if (ok) {
                        prefs.clearMasterFailures()
                        0
                    } else {
                        prefs.recordMasterFailure()
                    }
                    mainHandler.post {
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        dialog.dismiss()
                        if (ok) {
                            onAuthorized()
                        } else {
                            val msg = if (lockSec > 0) {
                                "Неверный пароль. Блокировка на $lockSec с"
                            } else {
                                "Неверный мастер-пароль"
                            }
                            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                            onCancelled?.invoke()
                        }
                    }
                }
            }
        }

        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                verify()
                true
            } else false
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { verify() }
            input.requestFocus()
        }
        dialog.show()
    }

    fun showSetPasswordDialog(
        activity: Activity,
        prefs: Prefs,
        onSaved: () -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (10 * density).toInt()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }
        val note = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "Запомните пароль: при утере сброс возможен только очисткой данных приложения."
            setPadding(0, 0, 0, padV)
        }
        val first = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Новый мастер-пароль (мин. 4 символа)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setSingleLine(true)
        }
        val confirm = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Повторите мастер-пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
        }
        box.addView(note)
        box.addView(first)
        box.addView(confirm)

        var saving = false
        val dialog = AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
            .setTitle(if (prefs.hasMasterPassword()) "Сменить мастер-пароль" else "Задать мастер-пароль")
            .setView(box)
            .setPositiveButton("Сохранить", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }

        val save = {
            if (!saving) {
                val p1 = first.text?.toString().orEmpty()
                val p2 = confirm.text?.toString().orEmpty()
                when {
                    p1.length < 4 -> {
                        Toast.makeText(activity, "Минимум 4 символа", Toast.LENGTH_SHORT).show()
                    }
                    p1 != p2 -> {
                        Toast.makeText(activity, "Пароли не совпадают", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        saving = true
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
                        first.isEnabled = false
                        confirm.isEnabled = false
                        cryptoExecutor.execute {
                            prefs.setMasterPassword(p1)
                            mainHandler.post {
                                if (activity.isFinishing || activity.isDestroyed) return@post
                                dialog.dismiss()
                                Toast.makeText(activity, "Мастер-пароль сохранён", Toast.LENGTH_SHORT).show()
                                onSaved()
                            }
                        }
                    }
                }
            }
        }

        confirm.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                save()
                true
            } else false
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { save() }
            first.requestFocus()
        }
        dialog.show()
    }

    fun showQuietHoursPauseDialog(
        activity: Activity,
        prefs: Prefs,
        onChanged: () -> Unit
    ) {
        val options = arrayOf(
            "Пауза на 15 минут",
            "Пауза на 30 минут",
            "Пауза на 60 минут"
        )
        val minutes = intArrayOf(15, 30, 60)
        AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
            .setTitle("Временная пауза «Тихого часа»")
            .setItems(options) { _, which ->
                val min = minutes[which]
                prefs.pauseQuietHoursForMinutes(min)
                Toast.makeText(activity, "Тихий час на паузе ($min мин)", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
