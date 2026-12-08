package com.atgaming.phone

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** The app is Hebrew: every screen and dialog right-to-left, system buttons in Hebrew. */
object HebrewLocale
{
	private val HEBREW = Locale("iw")

	fun wrap(base: Context): Context
	{
		val config = Configuration(base.resources.configuration)
		config.setLocale(HEBREW)
		config.setLayoutDirection(HEBREW)
		return base.createConfigurationContext(config)
	}
}
