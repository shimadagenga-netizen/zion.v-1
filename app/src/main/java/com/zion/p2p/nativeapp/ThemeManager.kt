package com.zion.p2p.nativeapp

import android.content.Context
import android.graphics.Color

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

    fun isFelix(ctx: Context): Boolean = getTheme(ctx) == THEME_FELIX

    fun accentColor(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FF80CF") else Color.parseColor("#00FF41")
    fun accentSoft(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FFC2EA") else Color.parseColor("#80FF9E")
    fun textPrimary(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#FFF2FB") else Color.parseColor("#EAFFEF")
    fun textHint(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#A8FFC0E8") else Color.parseColor("#8880FF9E")
    fun drawerBg(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#F0180920") else Color.parseColor("#F0040E07")
    fun borderColor(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#70FF80CF") else Color.parseColor("#6600FF41")
    fun cardFallbackBg(ctx: Context): Int = if (isFelix(ctx)) Color.parseColor("#55240C30") else Color.parseColor("#5506180C")
}
