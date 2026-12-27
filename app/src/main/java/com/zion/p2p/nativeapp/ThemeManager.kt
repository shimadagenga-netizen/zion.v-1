package com.zion.p2p.nativeapp

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

data class WallpaperItem(
    val id: String,
    val label: String,
    val assetFile: String?, // null for "rain" or "off"
    val isFelix: Boolean
)

object ThemeManager {
    const val THEME_MATRIX = "matrix"
    const val THEME_FELIX = "felix"

    const val GLASS_ULTRA = "ultra"
    const val GLASS_ECO = "eco"
    const val GLASS_OFF = "off"

    val WALLPAPERS = listOf(
        WallpaperItem("rain", "Дождь", null, false),
        WallpaperItem("off", "Выкл", null, false),
        WallpaperItem("pills", "Таблетки", "wallpapers/wp_pills.jpg", false),
        WallpaperItem("trinity", "Тринити", "wallpapers/wp_trinity.jpg", false),
        WallpaperItem("corridor", "Коридор", "wallpapers/wp_corridor.jpg", false),
        WallpaperItem("twins", "Близнецы", "wallpapers/wp_twins.jpg", false),
        WallpaperItem("smith", "Смит", "wallpapers/wp_smith.jpg", false),
        WallpaperItem("oracle", "Пифия", "wallpapers/wp_oracle.jpg", false),
        WallpaperItem("sakura", "🌸 Сакура", "wallpapers/wp_sakura.jpg", true),
        WallpaperItem("cafe", "🎀 Кафе", "wallpapers/wp_cafe.jpg", true),
        WallpaperItem("balcony", "🌙 Балкон", "wallpapers/wp_balcony.jpg", true),
        WallpaperItem("neon", "💗 Неон", "wallpapers/wp_neon.jpg", true)
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("zion_native_prefs", Context.MODE_PRIVATE)

    fun getTheme(ctx: Context): String = prefs(ctx).getString("theme", THEME_MATRIX) ?: THEME_MATRIX
    fun setTheme(ctx: Context, theme: String) { prefs(ctx).edit().putString("theme", theme).apply() }

    fun getWallpaper(ctx: Context): String = prefs(ctx).getString("wallpaper", "rain") ?: "rain"
    fun setWallpaper(ctx: Context, wpId: String) { prefs(ctx).edit().putString("wallpaper", wpId).apply() }

    fun getGlassMode(ctx: Context): String = prefs(ctx).getString("glass_mode", GLASS_ULTRA) ?: GLASS_ULTRA
    fun setGlassMode(ctx: Context, mode: String) { prefs(ctx).edit().putString("glass_mode", mode).apply() }

    // Default OFF per user request: pure borderless Liquid Glass!
    fun showBubbleBorders(ctx: Context): Boolean = prefs(ctx).getBoolean("show_bubble_borders", false)
    fun setShowBubbleBorders(ctx: Context, show: Boolean) { prefs(ctx).edit().putBoolean("show_bubble_borders", show).apply() }

    fun isSfxEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("sfx_enabled", true)
    fun setSfxEnabled(ctx: Context, enabled: Boolean) { prefs(ctx).edit().putBoolean("sfx_enabled", enabled).apply() }

    fun isFelix(ctx: Context): Boolean = getTheme(ctx) == THEME_FELIX

    // Zero stray green in Felix Kawaii theme!
    fun accentColor(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FF7AC8") else Color.parseColor("#00FF41")
    fun accentDeep(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#E64A9E") else Color.parseColor("#00C835")
    fun accentSoft(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FFC8EC") else Color.parseColor("#88FFAA")
    fun onAccentText(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FFFFFF") else Color.parseColor("#021608")
    fun textPrimary(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FFF5FC") else Color.parseColor("#EEFFF2")
    fun textSecondary(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#D8FFD8F2") else Color.parseColor("#C4A0FFBA")
    fun textHint(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#A8FFC8EC") else Color.parseColor("#8880FF9E")
    fun drawerBg(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#F41C0B24") else Color.parseColor("#F4040E07")
    fun surfaceCard(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#38FF7AC8") else Color.parseColor("#2400FF41")
    fun borderColor(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#80FF8AD2") else Color.parseColor("#6600FF41")
    fun subtleStroke(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#44FF8AD2") else Color.parseColor("#3800FF41")
    fun cardFallbackBg(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#58260E32") else Color.parseColor("#5806180C")
    fun bubbleFallbackMe(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#7A46184C") else Color.parseColor("#7A082A16")
    fun bubbleFallbackPeer(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#74281234") else Color.parseColor("#74081A10")
    fun dangerColor(): Int = Color.parseColor("#FF5277")

    fun pillDrawable(
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokePx: Int = 0,
        radiusPx: Float = 48f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(fillColor)
        if (strokePx > 0 && strokeColor != Color.TRANSPARENT) {
            setStroke(strokePx, strokeColor)
        }
    }

    fun circleDrawable(
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokePx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        if (strokePx > 0 && strokeColor != Color.TRANSPARENT) {
            setStroke(strokePx, strokeColor)
        }
    }
}
