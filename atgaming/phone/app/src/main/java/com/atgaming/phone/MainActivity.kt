package com.atgaming.phone

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.atgaming.phone.tv.SubtitleHub
import com.atgaming.phone.tv.SubtitleServer
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity()
{
	private lateinit var pairing: PairingPrompt
	private val handler = Handler(Looper.getMainLooper())
	private val hubListener: () -> Unit = { updateTv() }
	private val refresh = object : Runnable
	{
		override fun run() { updateTv(); handler.postDelayed(this, 3000) }
	}

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_main)
		pairing = PairingPrompt(this)
		// Debug builds only: forward a test page to the Xbox screen (automated tests)
		if(BuildConfig.DEBUG) intent.getStringExtra("test_url")?.let {
			startActivity(android.content.Intent(this, XboxActivity::class.java).putExtra("test_url", it))
		}
		if(savedInstanceState == null && !SetupActivity.isDone(this) && intent.getStringExtra("test_url") == null)
			startActivity(Intent(this, SetupActivity::class.java))
		findViewById<View>(R.id.playCard).setOnClickListener { startActivity(Intent(this, XboxActivity::class.java)) }
		findViewById<View>(R.id.tileInstall).setOnClickListener {
			startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TV_ONLY, true))
		}
		findViewById<View>(R.id.tilePs).setOnClickListener {
			MaterialAlertDialogBuilder(this).setTitle(R.string.tile_ps).setMessage(R.string.ps_soon)
				.setPositiveButton(R.string.pair_allow, null).showRtl()
		}
		findViewById<View>(R.id.tileHelp).setOnClickListener {
			MaterialAlertDialogBuilder(this).setTitle(R.string.help_title).setMessage(R.string.help_text)
				.setPositiveButton(R.string.pair_allow, null).showRtl()
		}
		findViewById<View>(R.id.tileSettings).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
		findViewById<View>(R.id.tvCard).setOnClickListener { findViewById<View>(R.id.tileHelp).performClick() }
		findViewById<View>(R.id.chipTranslate).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
		findViewById<View>(R.id.chipTv).setOnClickListener { findViewById<View>(R.id.tvCard).performClick() }
		findViewById<View>(R.id.chipConsoleDot).backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.at_cyan))
	}

	override fun onResume()
	{
		super.onResume()
		(application as App).server.start()
		pairing.resume()
		SubtitleHub.addListener(hubListener)
		handler.post(refresh)
		val prefs = Prefs(this)
		val info = when
		{
			prefs.translationEngine != "claude" -> R.string.translation_info_local
			prefs.claudeApiKey.isBlank() -> R.string.translation_info_claude_nokey
			else -> R.string.translation_info_claude
		}
		findViewById<TextView>(R.id.translationInfo).setText(info)
		val claude = info == R.string.translation_info_claude
		findViewById<TextView>(R.id.chipTranslateText).setText(if(claude) R.string.home_chip_claude else R.string.home_chip_local)
		findViewById<View>(R.id.chipTranslateDot).backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this,
			if(info == R.string.translation_info_claude_nokey) R.color.at_amber else R.color.at_purple))
	}

	override fun onPause()
	{
		super.onPause()
		pairing.pause()
		SubtitleHub.removeListener(hubListener)
		handler.removeCallbacks(refresh)
	}

	private fun updateTv()
	{
		val tvs = SubtitleHub.connectedTvs()
		val title = findViewById<TextView>(R.id.tvTitle)
		val desc = findViewById<TextView>(R.id.tvDesc)
		val dot = findViewById<View>(R.id.tvDot)
		if(tvs.isNotEmpty())
		{
			title.setText(R.string.tv_connected_title)
			desc.text = getString(R.string.tv_connected_desc, tvs.joinToString(", "))
			dot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.at_green))
		}
		else
		{
			title.setText(R.string.tv_waiting_title)
			val ip = SubtitleServer.localAddress()
			desc.text = if(ip == null) getString(R.string.tv_no_wifi) else getString(R.string.tv_waiting_desc, ip)
			dot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.at_amber))
		}
		val on = tvs.isNotEmpty()
		findViewById<TextView>(R.id.chipTvText).setText(if(on) R.string.home_chip_tv_on else R.string.home_chip_tv_off)
		findViewById<View>(R.id.chipTvDot).backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, if(on) R.color.at_green else R.color.at_amber))
	}
}
