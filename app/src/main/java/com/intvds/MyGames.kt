package com.intvds

import android.content.Context

/** Favourite games and recently played ones, by file name in the game folder. Kept on the device. */
object MyGames {
    private const val MAX_RECENT = 30

    private fun prefs(c: Context) = c.getSharedPreferences("my_games", Context.MODE_PRIVATE)

    fun favorites(c: Context): Set<String> = prefs(c).getStringSet("favorites", null)?.toSet() ?: emptySet()

    fun isFavorite(c: Context, name: String) = name in favorites(c)

    fun setFavorite(c: Context, name: String, on: Boolean) {
        val set = favorites(c).toMutableSet()
        if (on) set += name else set -= name
        prefs(c).edit().putStringSet("favorites", set).apply()
    }

    /** Most recently played first. */
    fun recent(c: Context): List<String> =
        prefs(c).getString("recent", null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    fun played(c: Context, name: String) {
        val list = listOf(name) + recent(c).filter { it != name }
        prefs(c).edit().putString("recent", list.take(MAX_RECENT).joinToString("\n")).apply()
    }
}
