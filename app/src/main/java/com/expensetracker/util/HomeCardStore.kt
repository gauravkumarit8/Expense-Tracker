package com.autoexpensetracker.util

import android.content.Context

/**
 * Which optional Home cards are hidden and the salary the user entered by hand, on this phone
 * only. The salary is financial information, so "Delete all data" wipes this too. Not part of
 * the backup file: it is a display preference.
 */
object HomeCardStore {
    private const val PREFS = "home_cards"
    private const val KEY = "settings"

    fun load(context: Context): HomeCardSettings =
        HomeCards.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun save(context: Context, settings: HomeCardSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, HomeCards.encode(settings)).apply()
    }

    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }
}
