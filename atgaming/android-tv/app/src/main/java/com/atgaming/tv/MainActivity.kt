package com.atgaming.tv

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.media.tv.TvView
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Html
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Full screen HDMI picture (the console) with the phone's Hebrew subtitles on top.
 * TVs that do not let apps show HDMI can use the overlay mode instead ([OverlayService]).
 */
class MainActivity : Activity(), PhoneLink.Listener
{
	private lateinit var link: PhoneLink
	private val main = Handler(Looper.getMainLooper())
	private var tvView: TvView? = null
	private var inputs: List<TvInputInfo> = emptyList()
	private var input = 0
	private var connected = false
	private var hdmiHint = ""
	private var lastSub = PhoneLink.Subtitle("", "", 48, 26, true)
	private val hidePill = Runnable { findViewById<View>(R.id.pill).visibility = View.GONE }
	private val hideSample = Runnable { if(lastSub.text.isBlank()) findViewById<View>(R.id.subtitle).visibility = View.GONE }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_main)
		link = PhoneLink(this, this)
		keyLabel(R.id.keyHdmi, "◀ ▶", R.string.keys_hdmi)
		keyLabel(R.id.keySize, "▲ ▼", R.string.keys_size)
		keyLabel(R.id.keyOk, "OK", R.string.keys_ok)
		keyLabel(R.id.keyBack, getString(R.string.keys_back_label), R.string.keys_back)
		findViewById<View>(R.id.overlayButton).setOnClickListener { startOverlay() }
		setDot(R.id.phoneDot, PhoneLink.Kind.WAIT)
		findViewById<TextView>(R.id.phoneText).setText(R.string.phone_searching)
		setupHdmi()
	}

	override fun onResume()
	{
		super.onResume()
		stopService(Intent(this, OverlayService::class.java))
		link.start()
		if(inputs.isNotEmpty() && tvView == null) showInput()
		showCard()
	}

	override fun onPause()
	{
		super.onPause()
		link.stop()
		// release the HDMI picture so the TV's own input switching keeps working
		tvView?.reset()
		(findViewById<ViewGroup>(R.id.videoFrame)).removeAllViews()
		tvView = null
	}

	// ---------------------------------------------------------------- HDMI

	private fun setupHdmi()
	{
		val tim = getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
		inputs = try
		{
			tim?.tvInputList.orEmpty()
				.filter { it.type == TvInputInfo.TYPE_HDMI && it.isPassthroughInput }
				// an HDMI port and the CEC device behind it can both be listed: keep the ports
				.filter { it.parentId == null }
				.sortedBy { it.loadLabel(this).toString() }
		}
		catch(_: Exception) { emptyList() }
		input = getSharedPreferences("ui", MODE_PRIVATE).getInt("hdmi", 0).coerceIn(0, maxOf(0, inputs.size - 1))
		if(inputs.isEmpty())
		{
			setDot(R.id.hdmiDot, PhoneLink.Kind.BAD)
			findViewById<TextView>(R.id.hdmiText).setText(R.string.hdmi_none)
			hdmiHint = getString(R.string.hdmi_none_hint)
			hint(hdmiHint)
		}
	}

	private fun label(i: Int): String = inputs[i].loadLabel(this)?.toString()?.takeIf { it.isNotBlank() } ?: getString(R.string.hdmi_label, i + 1)

	private fun showInput()
	{
		if(inputs.isEmpty()) return
		val info = inputs[input]
		getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("hdmi", input).apply()
		val name = label(input)
		setHdmi(PhoneLink.Kind.WAIT, getString(R.string.hdmi_loading, name))
		val frame = findViewById<FrameLayout>(R.id.videoFrame)
		val view = tvView ?: TvView(this).also {
			frame.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
			tvView = it
		}
		view.setCallback(object : TvView.TvInputCallback()
		{
			override fun onVideoAvailable(inputId: String) { setHdmi(PhoneLink.Kind.OK, name); hdmiHint = "" }
			override fun onVideoUnavailable(inputId: String, reason: Int)
			{
				setHdmi(PhoneLink.Kind.BAD, getString(R.string.hdmi_no_signal, name))
			}
			override fun onConnectionFailed(inputId: String) { blocked(name) }
			override fun onDisconnected(inputId: String) { blocked(name) }
		})
		try { view.tune(info.id, TvContract.buildChannelUriForPassthroughInput(info.id)) }
		catch(_: Exception) { blocked(name) }
	}

	private fun blocked(name: String)
	{
		setHdmi(PhoneLink.Kind.BAD, getString(R.string.hdmi_blocked, name))
		hdmiHint = getString(R.string.hdmi_blocked_hint)
		hint(hdmiHint)
	}

	private fun changeInput(step: Int)
	{
		showCard()
		if(inputs.isEmpty()) return
		input = (input + step + inputs.size) % inputs.size
		showInput()
		pill(PhoneLink.Kind.OK, label(input))
	}

	// ---------------------------------------------------------------- overlay mode

	private fun startOverlay()
	{
		if(Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this))
		{
			hint(getString(R.string.overlay_need_permission))
			try
			{
				startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
			}
			catch(_: ActivityNotFoundException) { hint(getString(R.string.overlay_no_settings)) }
			return
		}
		val intent = Intent(this, OverlayService::class.java)
		if(Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
		// open the console's HDMI in the TV's own player (game mode, lowest delay)
		val target = inputs.getOrNull(input)
		if(target != null) try
		{
			startActivity(Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(target.id)))
		}
		catch(_: Exception) { moveTaskToBack(true) }
		else moveTaskToBack(true)
	}

	// ---------------------------------------------------------------- phone

	override fun onPhone(kind: PhoneLink.Kind, title: String, hint: String)
	{
		setDot(R.id.phoneDot, kind)
		findViewById<TextView>(R.id.phoneText).text = title
		// phone problems first; once the phone is fine, show the HDMI hint again
		hint(hint.ifEmpty { hdmiHint })
		val wasConnected = connected
		connected = kind == PhoneLink.Kind.OK
		if(connected && !wasConnected)
		{
			pill(PhoneLink.Kind.OK, title)
			main.postDelayed({ if(connected) hideCard() }, 3500)
		}
		if(!connected) showCard()
	}

	override fun onSubtitle(sub: PhoneLink.Subtitle)
	{
		if(sub.status.isNotEmpty() && sub.status != lastSub.status) pill(if(sub.text.isEmpty()) PhoneLink.Kind.WAIT else PhoneLink.Kind.OK, sub.status)
		lastSub = sub
		render(sub)
	}

	private fun render(sub: PhoneLink.Subtitle)
	{
		val v = findViewById<TextView>(R.id.subtitle)
		val h = window.decorView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
		SubtitleStyle.apply(v, sub, h) { SubtitleStyle.bottomMargin(v, it) }
	}

	private fun changeSize(step: Int)
	{
		val off = SubtitleStyle.changeSize(this, step)
		val sample = if(lastSub.text.isBlank()) lastSub.copy(text = getString(R.string.size_sample)) else lastSub
		render(sample)
		pill(PhoneLink.Kind.OK, getString(R.string.size_pill, sample.size + off))
		main.removeCallbacks(hideSample)
		main.postDelayed(hideSample, 2500)
	}

	// ---------------------------------------------------------------- remote control

	override fun dispatchKeyEvent(event: KeyEvent): Boolean
	{
		if(event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
		val card = findViewById<View>(R.id.card).visibility == View.VISIBLE
		when(event.keyCode)
		{
			KeyEvent.KEYCODE_DPAD_LEFT -> { changeInput(-1); return true }
			KeyEvent.KEYCODE_DPAD_RIGHT -> { changeInput(1); return true }
			KeyEvent.KEYCODE_DPAD_UP -> { changeSize(4); return true }
			KeyEvent.KEYCODE_DPAD_DOWN -> { changeSize(-4); return true }
			KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
				if(!card) { showCard(); return true }
			KeyEvent.KEYCODE_MENU -> { if(card) hideCard() else showCard(); return true }
			KeyEvent.KEYCODE_BACK ->
				if(card && connected) { hideCard(); return true }
		}
		return super.dispatchKeyEvent(event)
	}

	// ---------------------------------------------------------------- small bits

	private fun showCard()
	{
		findViewById<View>(R.id.card).visibility = View.VISIBLE
		findViewById<View>(R.id.overlayButton).requestFocus()
	}

	private fun hideCard() { findViewById<View>(R.id.card).visibility = View.GONE }

	private fun hint(s: String) { findViewById<TextView>(R.id.hint).text = s }

	private fun setHdmi(kind: PhoneLink.Kind, text: String)
	{
		setDot(R.id.hdmiDot, kind)
		findViewById<TextView>(R.id.hdmiText).text = text
	}

	private fun setDot(id: Int, kind: PhoneLink.Kind)
	{
		findViewById<View>(id).backgroundTintList = ColorStateList.valueOf(getColor(when(kind)
		{
			PhoneLink.Kind.OK -> R.color.at_green
			PhoneLink.Kind.WAIT -> R.color.at_amber
			PhoneLink.Kind.BAD -> R.color.at_red
		}))
	}

	private fun pill(kind: PhoneLink.Kind, text: String)
	{
		setDot(R.id.pillDot, kind)
		findViewById<TextView>(R.id.pillText).text = text
		findViewById<View>(R.id.pill).visibility = View.VISIBLE
		main.removeCallbacks(hidePill)
		main.postDelayed(hidePill, 4000)
	}

	private fun keyLabel(id: Int, key: String, text: Int)
	{
		findViewById<TextView>(id).text = Html.fromHtml("<b><font color='#00E5FF'>⁦$key⁩</font></b>&nbsp; ${getString(text)}", Html.FROM_HTML_MODE_LEGACY)
	}
}
