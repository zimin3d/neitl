package com.neitl.launcher.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.neitl.launcher.R
import com.neitl.launcher.data.AppItem
import com.neitl.launcher.data.AppRepository

class DrawerAppAdapter(
    private val appRepo: AppRepository,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: (AppItem) -> Unit
) : RecyclerView.Adapter<DrawerAppAdapter.Holder>() {

    private var items: List<AppItem> = emptyList()
    private var favorites: Set<String> = emptySet()
    private var showIcons: Boolean = true
    private var fontScale: Float = 1.0f
    private var boldText: Boolean = false
    private var theme: ThemePalette = ThemeManager.palette(ThemeId.OLED)

    fun applyTheme(palette: ThemePalette) {
        if (theme.id != palette.id) {
            theme = palette
            notifyDataSetChanged()
        }
    }

    fun applyTypography(scale: Float, bold: Boolean) {
        if (fontScale != scale || boldText != bold) {
            fontScale = scale
            boldText = bold
            notifyDataSetChanged()
        }
    }

    fun submit(apps: List<AppItem>, favs: Set<String>, showIcons: Boolean) {
        items = apps
        favorites = favs
        this.showIcons = showIcons
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_drawer_app, parent, false)
        v.isFocusable = true
        v.background = ThemeManager.rowRippleDrawable(theme)
        return Holder(v)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val app = items[position]
        if (showIcons) {
            holder.icon.visibility = View.VISIBLE
            appRepo.bindIcon(app.packageName, holder.icon)
        } else {
            holder.icon.visibility = View.GONE
            holder.icon.setImageDrawable(null)
        }
        holder.label.text = app.label
        holder.label.setTextColor(theme.textPrimary)
        holder.star.setTextColor(theme.textSecondary)
        holder.star.visibility = if (app.packageName in favorites) View.VISIBLE else View.GONE
        ThemeManager.applyTypography(holder.itemView, fontScale, boldText)
        holder.itemView.setOnClickListener { onClick(app) }
        holder.itemView.setOnLongClickListener {
            onLongClick(app)
            true
        }
    }

    override fun getItemCount(): Int = items.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.appIcon)
        val label: TextView = view.findViewById(R.id.appLabel)
        val star: TextView = view.findViewById(R.id.appStar)
    }
}
