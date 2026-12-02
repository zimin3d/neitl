package com.neitl.launcher.ui.blocks

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.widget.EditText
import com.neitl.launcher.data.AppItem
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.FolderItem
import com.neitl.launcher.data.Prefs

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
        val isFav = app.packageName in prefs.getFavorites()
        val options = arrayOf(
            if (isFav) "Убрать из избранного" else "Добавить в избранное",
            "О приложении",
            "Удалить"
        )
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(app.label)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        prefs.toggleFavorite(app.packageName)
                        onFavoritesChanged()
                        onDrawerChanged()
                    }
                    1 -> appRepo.openAppInfo(app.packageName)
                    2 -> appRepo.uninstall(app.packageName)
                }
            }
            .show()
    }

    fun showFavoritePickerDialog() {
        val apps = appRepo.getAllApps()
        if (apps.isEmpty()) return
        val currentFavs = prefs.getFavorites().toMutableSet()
        val labels = apps.map { it.label }.toTypedArray()
        val checked = apps.map { it.packageName in currentFavs }.toBooleanArray()

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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

    fun showCreateFolderDialog() {
        val input = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            hint = "Например: Работа, Медиа..."
            setSingleLine(true)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
                    showFolderAppsPickerDialog(newFolder)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    fun showFolderContextDialog(folder: FolderItem) {
        val options = arrayOf(
            "Изменить приложения",
            "Переименовать",
            "Удалить папку"
        )
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Папка: ${folder.name}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showFolderAppsPickerDialog(folder)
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

    fun showRenameFolderDialog(folder: FolderItem) {
        val input = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            setText(folder.name)
            setSelection(folder.name.length)
            setSingleLine(true)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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

    fun showFolderAppsPickerDialog(folder: FolderItem) {
        val apps = appRepo.getAllApps()
        if (apps.isEmpty()) return
        val selected = folder.packages.toMutableSet()
        val labels = apps.map { it.label }.toTypedArray()
        val checked = apps.map { it.packageName in selected }.toBooleanArray()

        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
