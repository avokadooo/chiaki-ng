package com.atgaming.phone.ps

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.atgaming.phone.showRtl
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.atgaming.phone.App
import com.atgaming.phone.HebrewLocale
import com.atgaming.phone.PairingPrompt
import com.atgaming.phone.Prefs
import com.atgaming.phone.R
import com.atgaming.phone.engine.ClaudeTranslator
import com.atgaming.phone.engine.FrameSource
import com.atgaming.phone.engine.SubtitleRegion
import com.atgaming.phone.engine.SubtitleTranslator
import com.atgaming.phone.tv.SubtitleHub
import com.metallic.chiaki.lib.ChiakiAudio
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.lib.ConnectedEvent
import com.metallic.chiaki.lib.CreateError
import com.metallic.chiaki.lib.Event
import com.metallic.chiaki.lib.LoginPinRequestEvent
import com.metallic.chiaki.lib.QuitEvent
import com.metallic.chiaki.lib.Session
import com.metallic.chiaki.lib.VideoFPSPreset
import com.metallic.chiaki.lib.VideoResolutionPreset

/**
 * PlayStation Remote Play (chiaki) used only to read the picture: the game keeps playing on the TV over HDMI
 * with the console's own controller. The sound is muted and nothing is ever pressed from the phone.
 */
class PsStreamActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_MAC = "mac"
	}

	private lateinit var store: PsStore
	private lateinit var console: PsStore.Console
	private lateinit var prefs: Prefs
	private lateinit var pairing: PairingPrompt
	private lateinit var video: TextureView
	private lateinit var statusText: TextView
	private lateinit var statusDot: View
	private lateinit var centerText: TextView
	private lateinit var previewText: TextView
	private lateinit var debugText: TextView
	private lateinit var dimOverlay: View

	private val main = Handler(Looper.getMainLooper())
	private var session: Session? = null
	private var surface: Surface? = null
	private var connected = false
	private var translator: SubtitleTranslator? = null
	private var source: TextureFrameSource? = null
	private var quitText: String? = null

	private val ticker = object : Runnable
	{
		override fun run()
		{
			updateStatus()
			main.postDelayed(this, 1000)
		}
	}

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		store = PsStore(this)
		val c = store.find(intent.getStringExtra(EXTRA_MAC))
		if(c == null) { finish(); return }
		console = c
		prefs = Prefs(this)
		pairing = PairingPrompt(this)
		setContentView(R.layout.activity_ps_stream)
		window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

		video = findViewById(R.id.videoView)
		statusText = findViewById(R.id.statusText)
		statusDot = findViewById(R.id.statusDot)
		centerText = findViewById(R.id.centerText)
		previewText = findViewById(R.id.previewText)
		debugText = findViewById(R.id.debugText)
		dimOverlay = findViewById(R.id.dimOverlay)
		findViewById<View>(R.id.dimButton).setOnClickListener { setDim(true) }
		dimOverlay.setOnClickListener { setDim(false) }
		findViewById<View>(R.id.reloadButton).setOnClickListener { stopSession(); startSession() }
		findViewById<View>(R.id.closeButton).setOnClickListener { finish() }

		// keep the picture 16:9 so the subtitle strip is read from the right place
		val frame = findViewById<FrameLayout>(R.id.videoFrame)
		frame.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
			val w = r - l; val h = b - t
			if(w <= 0 || h <= 0) return@addOnLayoutChangeListener
			val (vw, vh) = if(w * 9 > h * 16) Pair(h * 16 / 9, h) else Pair(w, w * 9 / 16)
			val lp = video.layoutParams as FrameLayout.LayoutParams
			if(lp.width != vw || lp.height != vh) { lp.width = vw; lp.height = vh; video.post { video.layoutParams = lp } }
		}
		video.surfaceTextureListener = object : TextureView.SurfaceTextureListener
		{
			override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int)
			{
				surface = Surface(st)
				session?.setSurface(surface)
			}
			override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean
			{
				session?.setSurface(null)
				surface?.release()
				surface = null
				return true
			}
			override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
			override fun onSurfaceTextureUpdated(st: SurfaceTexture) { source?.let { it.frames++ } }
		}

		val src = TextureFrameSource(video)
		source = src
		translator = SubtitleTranslator(
			src,
			output = { text -> showSubtitle(text) },
			debug = if(prefs.debug) { line -> debugText.text = line } else null,
			claude = ClaudeTranslator.fromPreferences(prefs),
			slangEnabled = prefs.slangEnabled).also { it.start() }
		debugText.visibility = if(prefs.debug) View.VISIBLE else View.GONE

		// the game's sound stays on the TV
		ChiakiAudio.setMuted(true)
		startSession()
	}

	// ---------------------------------------------------------------- session

	private fun startSession()
	{
		if(session != null) return
		connected = false
		quitText = null
		center(getString(R.string.ps_connecting_to, console.name))
		val profile = try { ConnectVideoProfile.preset(VideoResolutionPreset.RES_720P, VideoFPSPreset.FPS_30, Codec.CODEC_H264) }
			catch(_: Throwable) { ConnectVideoProfile(1280, 720, 30, 10000, Codec.CODEC_H264) }
		val info = ConnectInfo(console.ps5, console.host, console.registKey, console.rpKey, profile)
		try
		{
			val s = Session(info, null, false)
			s.eventCallback = { e -> main.post { onEvent(e) } }
			s.start()
			surface?.let { s.setSurface(it) }
			session = s
		}
		catch(e: CreateError)
		{
			quit(getString(R.string.ps_error, e.errorCode.toString()))
		}
	}

	private fun stopSession()
	{
		session?.let { it.stop(); it.dispose() }
		session = null
		connected = false
	}

	private fun onEvent(e: Event)
	{
		when(e)
		{
			is ConnectedEvent -> { connected = true; center(null) }
			is LoginPinRequestEvent -> askLoginPin(e.pinIncorrect)
			is QuitEvent ->
			{
				stopSession()
				quit(e.reasonString?.takeIf { it.isNotBlank() }?.let { getString(R.string.ps_quit_reason, it) }
					?: getString(R.string.ps_quit))
			}
			else -> {}
		}
	}

	private fun quit(text: String)
	{
		quitText = text
		center(text)
		showSubtitle(null)
	}

	/** Consoles with a user passcode ask for it at every connection. */
	private fun askLoginPin(incorrect: Boolean)
	{
		val edit = EditText(this).apply {
			inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
			hint = "••••"
		}
		MaterialAlertDialogBuilder(this)
			.setTitle(if(incorrect) R.string.ps_login_pin_wrong else R.string.ps_login_pin_title)
			.setMessage(R.string.ps_login_pin_desc)
			.setView(edit)
			.setPositiveButton(R.string.ps_ok) { _, _ -> session?.setLoginPin(edit.text.toString()) }
			.setNegativeButton(R.string.ps_cancel) { _, _ -> finish() }
			.setCancelable(false)
			.showRtl()
	}

	// ---------------------------------------------------------------- ui

	private fun center(text: String?)
	{
		centerText.text = text ?: ""
		centerText.visibility = if(text == null) View.GONE else View.VISIBLE
	}

	private fun showSubtitle(text: String?)
	{
		SubtitleHub.setSubtitle(text)
		previewText.text = text ?: ""
		previewText.visibility = if(text.isNullOrBlank()) View.GONE else View.VISIBLE
	}

	private fun updateStatus()
	{
		val tvs = SubtitleHub.connectedTvs()
		SubtitleHub.setStatus(getString(if(connected) R.string.tv_status_running else R.string.tv_status_ps_connecting))
		val tvPart = if(tvs.isEmpty()) getString(R.string.xbox_tv_none) else tvs.joinToString(", ")
		statusText.text = when
		{
			connected -> getString(R.string.xbox_running, tvPart)
			quitText != null -> getString(R.string.ps_disconnected)
			else -> getString(R.string.ps_connecting)
		}
		val color = when
		{
			connected && tvs.isNotEmpty() -> R.color.at_green
			connected -> R.color.at_amber
			else -> R.color.at_text_secondary
		}
		statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, color))
	}

	private fun setDim(dim: Boolean)
	{
		dimOverlay.visibility = if(dim) View.VISIBLE else View.GONE
		val lp = window.attributes
		lp.screenBrightness = if(dim) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
		window.attributes = lp
	}

	override fun onResume()
	{
		super.onResume()
		(application as App).server.start()
		pairing.resume()
		main.post(ticker)
	}

	override fun onPause()
	{
		super.onPause()
		pairing.pause()
		main.removeCallbacks(ticker)
	}

	override fun onDestroy()
	{
		main.removeCallbacks(ticker)
		translator?.release()
		translator = null
		stopSession()
		if(::store.isInitialized && ::prefs.isInitialized)
		{
			SubtitleHub.setSubtitle(null)
			SubtitleHub.setStatus(getString(R.string.tv_status_idle))
		}
		super.onDestroy()
	}

	/** Reads the subtitle strip from the decoded picture on the TextureView. */
	private class TextureFrameSource(private val view: TextureView) : FrameSource
	{
		override val name = "ps-remote-play"
		@Volatile var frames = 0L
		override val frameCount get() = frames

		override fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
		{
			view.post {
				val bmp = try { grab(region) } catch(_: Throwable) { null }
				handler.post { callback(bmp) }
			}
		}

		private fun grab(r: SubtitleRegion): Bitmap?
		{
			if(!view.isAvailable || frames == 0L || view.width < 16 || view.height < 16) return null
			// read at most 1280 px wide; the strip is cut from that
			val scale = minOf(1f, 1280f / view.width)
			val w = (view.width * scale).toInt()
			val h = (view.height * scale).toInt()
			val full = view.getBitmap(w, h) ?: return null
			val x = (r.left * w).toInt().coerceIn(0, w - 1)
			val y = (r.top * h).toInt().coerceIn(0, h - 1)
			val cw = ((r.right - r.left) * w).toInt().coerceIn(1, w - x)
			val ch = ((r.bottom - r.top) * h).toInt().coerceIn(1, h - y)
			val strip = Bitmap.createBitmap(full, x, y, cw, ch)
			if(strip !== full) full.recycle()
			return strip
		}
	}
}
