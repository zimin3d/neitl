package com.neitl.launcher.ui.blocks

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.widget.EditText
import android.widget.Toast
import com.neitl.launcher.data.AppItem
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.FolderItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.ui.MasterPasswordDialog
import com.neitl.launcher.ui.ThemeManager

class LauncherDialogs(
    private val activity: Activity,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val dp: (Int) -> Int,
    private val onFavoritesChanged: () -> Unit,
    private val onDrawerChanged: () -> Unit,
    private val onFolderCreated: (String) -> Unit,
    private val onFolderDeleted: (String) -> Unit
) {

    fun showAppContextDialog(app: AppItem) {
        MasterPasswordDialog.requireAuth(activity, prefs, title = "Действия: ${app.label}") {
            val isFav = app.packageName in prefs.getFavorites()
            val blockSettings = prefs.isBlockSystemSettingsEnabled()
            val items = mutableListOf(
                if (isFav) "Убрать из избранного" else "Добавить в избранное",
                "Скрыть из списка"
            )
            if (!blockSettings) {
                items.add("О приложении")
                items.add("Удалить")
            }
            AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
                .setTitle(app.label)
                .setItems(items.toTypedArray()) { _, which ->
                    when (which) {
                        0 -> {
                            prefs.toggleFavorite(app.packageName)
                            onFavoritesChanged()
                            onDrawerChanged()
                        }
                        1 -> {
                            prefs.toggleHiddenApp(app.packageName)
                            if (prefs.isWhitelistModeEnabled()) {
                                prefs.setAllowedApps(prefs.getAllowedApps() - app.packageName)
                            }
                            if (prefs.isQuietHoursActiveNow()) {
                                prefs.setQuietHoursAllowedApps(prefs.getQuietHoursAllowedApps() - app.packageName)
                            }
                            Toast.makeText(activity, "Скрыто: ${app.label}", Toast.LENGTH_SHORT).show()
                            onFavoritesChanged()
                            onDrawerChanged()
                        }
                        2 -> appRepo.openAppInfo(app.packageName, prefs)
                        3 -> appRepo.uninstall(app.packageName, prefs)
                    }
                }
                .show()
        }
    }

    fun showFavoritePickerDialog() {
        MasterPasswordDialog.requireAuth(activity, prefs, title = "Избранные приложения") {
            val apps = appRepo.getVisibleApps(prefs)
            if (apps.isEmpty()) return@requireAuth
            val currentFavs = prefs.getFavorites().toMutableSet()
            val labels = apps.map { it.label }.toTypedArray()
            val checked = apps.map { it.packageName in currentFavs }.toBooleanArray()

            AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
                .setTitle("Избранные приложения")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    val pkg = apps[which].packageName
                    if (isChecked) currentFavs.add(pkg) else currentFavs.remove(pkg)
                }
                .setPositiveButton("Сохранить") { _, _ ->
                    val ordered = prefs.getFavorites().filter { it in currentFavs } +
                        apps.map { it.packageName }.filter { it in currentFavs && it !in prefs.getFavorites() }
                    prefs.setFavorites(ordered)
                    onFavoritesChanged()
                    onDrawerChanged()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    fun showCreateFolderDialog() {
        MasterPasswordDialog.requireAuth(activity, prefs, title = "Новая папка") {
            val input = EditText(activity).apply {
                typeface = Typeface.MONOSPACE
                hint = "Например: Работа, Медиа..."
                setSingleLine(true)
                setPadding(dp(20), dp(14), dp(20), dp(14))
            }
            AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
                .setTitle("Новая папка")
                .setView(input)
                .setPositiveButton("Далее") { _, _ ->
                    val name = input.text?.toString()?.trim().orEmpty()
                    if (name.isNotEmpty()) {
                        val newFolder = FolderItem(
                            id = "f_${System.currentTimeMillis()}",
                            name = name,
                            packages = emptyList()
                        )
                        prefs.saveFolders(prefs.getFolders() + newFolder)
                        onFolderCreated(newFolder.id)
                        onFavoritesChanged()
                        showFolderAppsPickerDialog(newFolder, skipAuth = true)
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    fun showFolderContextDialog(folder: FolderItem) {
        MasterPasswordDialog.requireAuth(activity, prefs, title = "Папка: ${folder.name}") {
            val options = arrayOf(
                "Изменить приложения",
                "Переименовать",
                "Удалить папку"
            )
            AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
                .setTitle("Папка: ${folder.name}")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> showFolderAppsPickerDialog(folder, skipAuth = true)
                        1 -> showRenameFolderDialog(folder)
                        2 -> {
                            prefs.saveFolders(prefs.getFolders().filterNot { it.id == folder.id })
                            onFolderDeleted(folder.id)
                            onFavoritesChanged()
                        }
                    }
                }
                .show()
        }
    }

    fun showRenameFolderDialog(folder: FolderItem) {
        val input = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            setText(folder.name)
            setSelection(folder.name.length)
            setSingleLine(true)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
            .setTitle("Переименовать папку")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isNotEmpty()) {
                    val updated = prefs.getFolders().map {
                        if (it.id == folder.id) it.copy(name = newName) else it
                    }
                    prefs.saveFolders(updated)
                    onFavoritesChanged()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    fun showFolderAppsPickerDialog(folder: FolderItem, skipAuth: Boolean = false) {
        val openPicker = {
            val apps = appRepo.getVisibleApps(prefs)
            if (apps.isNotEmpty()) {
                val selected = folder.packages.toMutableSet()
                val labels = apps.map { it.label }.toTypedArray()
                val checked = apps.map { it.packageName in selected }.toBooleanArray()

                AlertDialog.Builder(activity, ThemeManager.dialogTheme(prefs.getThemeId()))
                    .setTitle("Приложения в «${folder.name}»")
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                        val pkg = apps[which].packageName
                        if (isChecked) selected.add(pkg) else selected.remove(pkg)
                    }
                    .setPositiveButton("Сохранить") { _, _ ->
                        val ordered = folder.packages.filter { it in selected } +
                            apps.map { it.packageName }.filter { it in selected && it !in folder.packages }
                        val updated = prefs.getFolders().map {
                            if (it.id == folder.id) it.copy(packages = ordered) else it
                        }
                        prefs.saveFolders(updated)
                        onFavoritesChanged()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
        if (skipAuth) {
            openPicker()
        } else {
            MasterPasswordDialog.requireAuth(activity, prefs, title = "Папка: ${folder.name}") {
                openPicker()
            }
        }
    }
}
