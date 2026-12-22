package com.pulseforge.a16.autodetect

import android.content.Context

/**
 * Lightweight SharedPreferences store for zero-touch auto-detect settings,
 * custom user-added games, overlay docking preferences, and persistent notes.
 */
object AutoPrefs {
    private const val PREF = "pulseforge_auto_prefs"
    private const val KEY_AUTO_ENABLED = "auto_enabled"
    private const val KEY_AUTO_HIDE = "auto_hide_on_exit"
    private const val KEY_AUTO_DND = "auto_dnd_on_game"
    private const val KEY_RIGHT_EDGE = "overlay_right_edge"
    private const val KEY_EDGE_Y_FRAC = "overlay_y_frac"
    private const val KEY_CUSTOM_GAMES = "custom_game_pkgs"
    private const val KEY_IGNORED_GAMES = "ignored_game_pkgs"
    private const val KEY_SHORTHAND = "shorthand_note"
    private const val KEY_LAST_GAME = "last_detected_game"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isAutoEnabled(ctx: Context) = sp(ctx).getBoolean(KEY_AUTO_ENABLED, true)
    fun setAutoEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_AUTO_ENABLED, v).apply()

    fun isAutoHide(ctx: Context) = sp(ctx).getBoolean(KEY_AUTO_HIDE, true)
    fun setAutoHide(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_AUTO_HIDE, v).apply()

    fun isAutoDnd(ctx: Context) = sp(ctx).getBoolean(KEY_AUTO_DND, false)
    fun setAutoDnd(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_AUTO_DND, v).apply()

    fun isRightEdge(ctx: Context) = sp(ctx).getBoolean(KEY_RIGHT_EDGE, true)
    fun setRightEdge(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_RIGHT_EDGE, v).apply()

    fun getEdgeYFrac(ctx: Context) = sp(ctx).getFloat(KEY_EDGE_Y_FRAC, 0.34f).coerceIn(0.15f, 0.72f)
    fun setEdgeYFrac(ctx: Context, v: Float) = sp(ctx).edit().putFloat(KEY_EDGE_Y_FRAC, v.coerceIn(0.15f, 0.72f)).apply()

    fun getCustomGames(ctx: Context): Set<String> = sp(ctx).getStringSet(KEY_CUSTOM_GAMES, emptySet())?.toSet() ?: emptySet()
    fun toggleCustomGame(ctx: Context, pkg: String) {
        val cur = getCustomGames(ctx).toMutableSet()
        if (!cur.add(pkg)) cur.remove(pkg)
        sp(ctx).edit().putStringSet(KEY_CUSTOM_GAMES, cur).apply()
    }

    fun getIgnoredGames(ctx: Context): Set<String> = sp(ctx).getStringSet(KEY_IGNORED_GAMES, emptySet())?.toSet() ?: emptySet()

    fun getShorthandNote(ctx: Context): String = sp(ctx).getString(KEY_SHORTHAND, "") ?: ""
    fun setShorthandNote(ctx: Context, note: String) = sp(ctx).edit().putString(KEY_SHORTHAND, note).apply()

    fun getLastGame(ctx: Context): String = sp(ctx).getString(KEY_LAST_GAME, "none") ?: "none"
    fun setLastGame(ctx: Context, pkg: String) = sp(ctx).edit().putString(KEY_LAST_GAME, pkg).apply()
}
