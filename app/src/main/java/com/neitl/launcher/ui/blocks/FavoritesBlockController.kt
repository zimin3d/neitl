package com.neitl.launcher.ui.blocks

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.neitl.launcher.R
import com.neitl.launcher.data.AppItem
import com.neitl.launcher.data.AppRepository
import com.neitl.launcher.data.BlockType
import com.neitl.launcher.data.FolderItem
import com.neitl.launcher.data.Prefs
import com.neitl.launcher.ui.MasterPasswordDialog
import com.neitl.launcher.ui.ThemeManager
import java.util.Locale

class FavoritesBlockController(
    private val ui: UiChrome,
    private val prefs: Prefs,
    private val appRepo: AppRepository,
    private val ruLocale: Locale,
    private val columnCountProvider: () -> Int,
    private val onAppLongClick: (AppItem) -> Unit,
    private val onFolderLongClick: (FolderItem) -> Unit,
    private val onCreateFolder: () -> Unit,
    private val onPickFavorites: () -> Unit,
    private val onEditFolderApps: (FolderItem) -> Unit,
    private val onQuietHoursChanged: () -> Unit = {}
) {
    private var favoritesContainer: LinearLayout? = null
    var expandedFolderId: String? = null

    private sealed class FavTile {
        data class Folder(val item: FolderItem) : FavTile()
        data class App(val item: AppItem) : FavTile()
    }

    fun collapseExpandedFolder(): Boolean {
        if (expandedFolderId == null) return false
        expandedFolderId = null
        update()
        return true
    }

    fun clearViews() {
        favoritesContainer = null
    }

    fun build(): View {
        val ctx = ui.activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(10), 0, ui.dp(10))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(6))
        }

        val title = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            letterSpacing = 0.08f
            text = ctx.getString(R.string.section_favorites)
            setTextColor(ui.color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnNewFolder = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            text = "[+папка]"
            contentDescription = "Создать папку"
            gravity = Gravity.CENTER
            minHeight = ui.dp(44)
            setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
            background = ui.rowBg()
            isFocusable = true
            setTextColor(ui.color(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = ui.dp(8)
            }
            setOnClickListener { onCreateFolder() }
        }

        val btnAddFav = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = "[+]"
            contentDescription = "Выбрать избранные приложения"
            gravity = Gravity.CENTER
            minWidth = ui.dp(44)
            minHeight = ui.dp(44)
            background = ui.rowBg()
            isFocusable = true
            setTextColor(ui.color(R.color.text_secondary))
            setOnClickListener { onPickFavorites() }
        }

        header.addView(title)
        header.addView(btnNewFolder)
        header.addView(btnAddFav)
        root.addView(header)

        favoritesContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(favoritesContainer)
        ui.bindCollapsibleDraggableHeader(title, root, favoritesContainer!!, BlockType.FAVORITES) {
            ctx.getString(R.string.section_favorites)
        }
        return root
    }

    fun update() {
        val container = favoritesContainer ?: return
        val ctx = ui.activity
        container.removeAllViews()

        if (prefs.isQuietHoursActiveNow()) {
            val quietBadge = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = String.format("[ТИХИЙ ЧАС до %02d:00 · пауза]", prefs.getQuietHoursEnd())
                setTextColor(ui.theme.warn)
                background = ui.rowBg()
                minHeight = ui.dp(36)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(2), ui.dp(4), ui.dp(6), ui.dp(6))
                isFocusable = true
                setOnClickListener {
                    MasterPasswordDialog.requireAuth(ctx, prefs, "Пауза «Тихого часа»") {
                        MasterPasswordDialog.showQuietHoursPauseDialog(ctx, prefs) {
                            onQuietHoursChanged()
                        }
                    }
                }
            }
            container.addView(quietBadge)
        } else if (prefs.isQuietHoursEnabled() && prefs.isQuietHoursPaused()) {
            val remMin = prefs.getQuietHoursPauseRemainingMinutes()
            val pauseBadge = TextView(ctx).apply {
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                text = "[ПАУЗА «ТИХОГО ЧАСА» · $remMin мин · вернуть]"
                setTextColor(ui.theme.accent)
                background = ui.rowBg()
                minHeight = ui.dp(36)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(2), ui.dp(4), ui.dp(6), ui.dp(6))
                isFocusable = true
                setOnClickListener {
                    prefs.clearQuietHoursPause()
                    onQuietHoursChanged()
                }
            }
            container.addView(pauseBadge)
        }

        val allByPkg = appRepo.getVisibleApps(prefs).associateBy { it.packageName }
        val folders = prefs.getFolders().filter { folder ->
            !prefs.isQuietHoursActiveNow() && !prefs.isWhitelistModeEnabled() ||
                folder.packages.any { it in allByPkg }
        }
        val favApps = prefs.getFavorites().mapNotNull { allByPkg[it] }

        if (expandedFolderId != null && folders.none { it.id == expandedFolderId }) {
            expandedFolderId = null
        }

        val tiles: List<FavTile> = folders.map { FavTile.Folder(it) } + favApps.map { FavTile.App(it) }
        if (tiles.isEmpty()) {
            val emptyHint = if (prefs.isQuietHoursActiveNow()) {
                "в «Тихий час» доступны только разрешённые приложения"
            } else {
                "нажмите [+] или [+папка] чтобы добавить ярлыки"
            }
            container.addView(ui.makeMutedLine(emptyHint))
            ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
            return
        }

        val showIcons = prefs.showIcons()
        val cols = columnCountProvider()
        val rows = tiles.chunked(cols)
        rows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                if (rIdx < rows.lastIndex || expandedFolderId != null) lp.bottomMargin = ui.dp(8)
                layoutParams = lp
            }

            rowItems.forEachIndexed { cIdx, tile ->
                val chip = when (tile) {
                    is FavTile.Folder -> buildFolderChip(tile.item, cIdx < cols - 1)
                    is FavTile.App -> buildAppChip(tile.item, showIcons, cIdx < cols - 1)
                }
                row.addView(chip)
            }

            val missing = cols - rowItems.size
            for (i in 0 until missing) {
                val spacer = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (rowItems.size + i < cols - 1) marginEnd = ui.dp(6)
                    }
                }
                row.addView(spacer)
            }

            container.addView(row)
        }

        val openFolder = folders.firstOrNull { it.id == expandedFolderId }
        if (openFolder != null) {
            container.addView(buildExpandedFolderPanel(openFolder, allByPkg, showIcons, cols))
        }
        ThemeManager.applyTypography(container, prefs.getFontScale(), prefs.isBoldText())
    }

    private fun buildFolderChip(folder: FolderItem, addEndMargin: Boolean): View {
        val ctx = ui.activity
        val isOpen = folder.id == expandedFolderId
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.chipBg()
            isFocusable = true
            minimumHeight = ui.dp(48)
            setPadding(ui.dp(11), ui.dp(13), ui.dp(11), ui.dp(13))
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (addEndMargin) lp.marginEnd = ui.dp(6)
            layoutParams = lp
            contentDescription = "Папка ${folder.name}, приложений: ${folder.packages.size}"
            setOnClickListener {
                expandedFolderId = if (isOpen) null else folder.id
                update()
            }
            setOnLongClickListener {
                onFolderLongClick(folder)
                true
            }
            ui.attachPressScale(this)
        }
        val icon = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_folder)
            setColorFilter(ui.theme.textPrimary)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)).apply {
                marginEnd = ui.dp(8)
            }
        }
        val label = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = if (isOpen) "▾ ${folder.name}" else "${folder.name} (${folder.packages.size})"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(if (isOpen) R.color.accent_green else R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chip.addView(icon)
        chip.addView(label)
        return chip
    }

    private fun buildAppChip(app: AppItem, showIcons: Boolean, addEndMargin: Boolean): View {
        val ctx = ui.activity
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.chipBg()
            isFocusable = true
            minimumHeight = ui.dp(48)
            setPadding(ui.dp(11), ui.dp(13), ui.dp(11), ui.dp(13))
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (addEndMargin) lp.marginEnd = ui.dp(6)
            layoutParams = lp
            setOnClickListener { appRepo.launch(app.packageName, prefs) }
            setOnLongClickListener {
                onAppLongClick(app)
                true
            }
            ui.attachPressScale(this)
        }
        if (showIcons) {
            val icon = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)).apply {
                    marginEnd = ui.dp(8)
                }
            }
            appRepo.bindIcon(app.packageName, icon)
            chip.addView(icon)
        }
        val label = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = app.label
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ui.color(R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chip.addView(label)
        return chip
    }

    private fun buildExpandedFolderPanel(
        folder: FolderItem,
        allByPkg: Map<String, AppItem>,
        showIcons: Boolean,
        cols: Int
    ): View {
        val ctx = ui.activity
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.inputBg()
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val hdr = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(6))
        }

        val title = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "ПАПКА // ${folder.name.uppercase(ruLocale)}"
            setTextColor(ui.color(R.color.accent_green))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val editBtn = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            text = "[изменить]"
            contentDescription = "Изменить приложения в папке"
            gravity = Gravity.CENTER
            minHeight = ui.dp(40)
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            background = ui.rowBg()
            setTextColor(ui.color(R.color.text_secondary))
            setOnClickListener { onEditFolderApps(folder) }
        }

        val closeBtn = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 16f
            text = "×"
            contentDescription = "Свернуть папку"
            gravity = Gravity.CENTER
            minWidth = ui.dp(44)
            minHeight = ui.dp(40)
            background = ui.rowBg()
            setTextColor(ui.color(R.color.text_secondary))
            setOnClickListener {
                expandedFolderId = null
                update()
            }
        }

        hdr.addView(title)
        hdr.addView(editBtn)
        hdr.addView(closeBtn)
        panel.addView(hdr)

        val folderApps = folder.packages.mapNotNull { allByPkg[it] }
        if (folderApps.isEmpty()) {
            panel.addView(ui.makeMutedLine("папка пуста — нажмите [изменить]"))
            return panel
        }

        val rows = folderApps.chunked(cols)
        rows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                if (rIdx < rows.lastIndex) lp.bottomMargin = ui.dp(8)
                layoutParams = lp
            }
            rowItems.forEachIndexed { cIdx, app ->
                row.addView(buildAppChip(app, showIcons, cIdx < cols - 1))
            }
            val missing = cols - rowItems.size
            for (i in 0 until missing) {
                row.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (rowItems.size + i < cols - 1) marginEnd = ui.dp(6)
                    }
                })
            }
            panel.addView(row)
        }

        return panel
    }
}
