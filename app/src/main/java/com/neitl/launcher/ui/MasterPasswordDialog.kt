package com.neitl.launcher.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.neitl.launcher.data.Prefs

object MasterPasswordDialog {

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
            setSingleLine(true)
            setPadding(padH, padV, padH, padV)
        }

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(input)
            .setCancelable(true)
            .setOnCancelListener { onCancelled?.invoke() }
            .setPositiveButton("Войти") { _, _ ->
                val candidate = input.text?.toString().orEmpty()
                if (prefs.verifyMasterPassword(candidate)) {
                    prefs.clearMasterFailures()
                    onAuthorized()
                } else {
                    val lockSec = prefs.recordMasterFailure()
                    val msg = if (lockSec > 0) {
                        "Неверный пароль. Блокировка на $lockSec с"
                    } else {
                        "Неверный мастер-пароль"
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    onCancelled?.invoke()
                }
            }
            .setNegativeButton("Отмена") { _, _ ->
                onCancelled?.invoke()
            }
            .show()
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
        val first = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Новый мастер-пароль (мин. 4 символа)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirm = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Повторите мастер-пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        box.addView(first)
        box.addView(confirm)

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (prefs.hasMasterPassword()) "Сменить мастер-пароль" else "Задать мастер-пароль")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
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
                        prefs.setMasterPassword(p1)
                        Toast.makeText(activity, "Мастер-пароль сохранён", Toast.LENGTH_SHORT).show()
                        onSaved()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
