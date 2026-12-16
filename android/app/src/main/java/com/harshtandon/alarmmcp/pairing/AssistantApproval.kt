package com.harshtandon.alarmmcp.pairing

import android.content.Context
import androidx.core.content.edit

/** Whether the person has allowed an assistant on this phone. Disconnecting must clear it (#20). */
internal class AssistantApproval(context: Context) {
  private val preferences = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

  val given: Boolean
    get() = preferences.getBoolean("approved", false)

  fun record() = preferences.edit { putBoolean("approved", true) }
}
