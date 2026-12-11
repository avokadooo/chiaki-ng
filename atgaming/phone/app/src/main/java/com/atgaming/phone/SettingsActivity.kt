package com.atgaming.phone

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.atgaming.phone.tv.SubtitleHub

class SettingsActivity : AppCompatActivity()
{
	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		title = getString(R.string.settings_title)
		if(savedInstanceState == null)
			supportFragmentManager.beginTransaction().replace(android.R.id.content, SettingsFragment()).commit()
	}

	class SettingsFragment : PreferenceFragmentCompat()
	{
		override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?)
		{
			setPreferencesFromResource(R.xml.preferences, rootKey)
			findPreference<EditTextPreference>("claude_api_key")?.apply {
				setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
				summaryProvider = Preference.SummaryProvider<EditTextPreference> {
					getString(if(it.text.isNullOrBlank()) R.string.pref_claude_key_summary else R.string.pref_claude_key_set)
				}
			}
			findPreference<Preference>("version")?.summary = com.atgaming.phone.BuildConfig.VERSION_NAME
			findPreference<Preference>("tv_forget")?.setOnPreferenceClickListener {
				SubtitleHub.forgetAll()
				Toast.makeText(requireContext(), R.string.pref_tv_forget_done, Toast.LENGTH_SHORT).show()
				true
			}
			findPreference<Preference>("xbox_logout")?.setOnPreferenceClickListener {
				CookieManager.getInstance().removeAllCookies(null)
				WebStorage.getInstance().deleteAllData()
				Toast.makeText(requireContext(), R.string.pref_tv_forget_done, Toast.LENGTH_SHORT).show()
				true
			}
		}

		override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?)
		{
			super.onViewCreated(view, savedInstanceState)
			view.setBackgroundResource(R.drawable.at_bg_home)
			view.layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
		}
	}
}
