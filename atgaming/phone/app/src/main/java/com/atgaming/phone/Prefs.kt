package com.atgaming.phone

import android.content.Context
import androidx.preference.PreferenceManager

/** Settings typed on the phone. The Claude key stays on this phone only. */
class Prefs(context: Context)
{
	private val sp = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

	/** "local" (on-device + slang dictionary) or "claude" (needs [claudeApiKey]). */
	val translationEngine: String get() = sp.getString("translation_engine", "local") ?: "local"
	val claudeApiKey: String get() = (sp.getString("claude_api_key", "") ?: "").trim()
	val slangEnabled: Boolean get() = sp.getBoolean("slang_enabled", true)

	/** Subtitle text size on the TV, in pixels of a 1080p screen. */
	val tvTextSize: Int get() = sp.getString("tv_text_size", "48")?.toIntOrNull() ?: 48
	/** Distance of the subtitle from the bottom of the TV, % of the height. */
	val tvBottom: Int get() = sp.getString("tv_bottom", "26")?.toIntOrNull() ?: 26
	val tvBackground: Boolean get() = sp.getBoolean("tv_background", true)

	val desktopSite: Boolean get() = sp.getBoolean("xbox_desktop_site", true)
	val virtualGamepad: Boolean get() = sp.getBoolean("xbox_virtual_gamepad", false)
	val debug: Boolean get() = sp.getBoolean("debug", false)
}
