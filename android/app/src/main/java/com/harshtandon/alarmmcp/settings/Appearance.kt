package com.harshtandon.alarmmcp.settings

import android.content.Context
import androidx.core.content.edit

/** How the app looks. The ringing screen is dark whatever is chosen here. */
enum class Appearance { System, Light, Dark }

/** The person's chosen [Appearance], kept on this phone only. */
internal class AppearanceSetting(context: Context) {
  private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  fun read(): Appearance =
    Appearance.entries.firstOrNull { it.name == preferences.getString(KEY, null) }
      ?: Appearance.System

  fun write(appearance: Appearance) {
    preferences.edit { putString(KEY, appearance.name) }
  }

  private companion object {
    const val KEY = "appearance"
  }
}
