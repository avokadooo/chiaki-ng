package com.atgaming.phone

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.atgaming.phone.engine.ClaudeTranslator
import com.atgaming.phone.engine.SubtitleTranslator
import com.atgaming.phone.engine.WebViewFrameSource
import com.atgaming.phone.tv.SubtitleHub

/**
 * Xbox remote play from Microsoft's own site (xbox.com/play), inside the app.
 * The user signs in once on Microsoft's page; the game keeps playing on the TV over HDMI.
 * The subtitle strip is read from the streamed video, translated, and sent to the TV app.
 */
class XboxActivity : AppCompatActivity()
{
	companion object
	{
		const val START_URL = "https://www.xbox.com/en-US/play/consoles"

		/** Makes the site see an (idle) controller when it insists on one. Nothing is ever pressed. */
		private const val GAMEPAD_JS = """
(function(){
  if(window.__atPad)return; window.__atPad=1;
  var pad={id:'Xbox Wireless Controller (STANDARD GAMEPAD)',index:0,connected:true,mapping:'standard',
    timestamp:0,axes:[0,0,0,0],buttons:[],vibrationActuator:null};
  for(var i=0;i<17;i++)pad.buttons.push({pressed:false,touched:false,value:0});
  var orig=navigator.getGamepads?navigator.getGamepads.bind(navigator):null;
  navigator.getGamepads=function(){
    var r=[];try{r=orig?Array.prototype.slice.call(orig()):[];}catch(e){}
    for(var i=0;i<r.length;i++)if(r[i])return r;
    pad.timestamp=performance.now();return [pad,null,null,null];
  };
  try{var ev=new Event('gamepadconnected');ev.gamepad=pad;window.dispatchEvent(ev);}catch(e){}
})();"""
	}

	private lateinit var webView: WebView
	private lateinit var statusText: TextView
	private lateinit var statusDot: View
	private lateinit var previewText: TextView
	private lateinit var debugText: TextView
	private lateinit var dimOverlay: View
	private lateinit var fullscreenContainer: FrameLayout
	private lateinit var pairing: PairingPrompt
	private lateinit var prefs: Prefs

	private var source: WebViewFrameSource? = null
	private var translator: SubtitleTranslator? = null
	private var customView: View? = null
	private var customViewCallback: WebChromeClient.CustomViewCallback? = null
	private val handler = Handler(Looper.getMainLooper())

	private val ticker = object : Runnable
	{
		override fun run()
		{
			updateStatus()
			if(prefs.virtualGamepad) webView.evaluateJavascript(GAMEPAD_JS, null)
			handler.postDelayed(this, 1000)
		}
	}

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_xbox)
		window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
		prefs = Prefs(this)
		pairing = PairingPrompt(this)

		webView = findViewById(R.id.webView)
		statusText = findViewById(R.id.statusText)
		statusDot = findViewById(R.id.statusDot)
		previewText = findViewById(R.id.previewText)
		debugText = findViewById(R.id.debugText)
		dimOverlay = findViewById(R.id.dimOverlay)
		fullscreenContainer = findViewById(R.id.fullscreenContainer)

		findViewById<View>(R.id.dimButton).setOnClickListener { setDim(true) }
		dimOverlay.setOnClickListener { setDim(false) }
		findViewById<View>(R.id.reloadButton).setOnClickListener { webView.reload() }
		findViewById<View>(R.id.closeButton).setOnClickListener { finish() }

		setupWebView()
		if(savedInstanceState == null) {
			// Debug builds only: open a test page instead of xbox.com (used for automated tests)
			val testUrl = if(BuildConfig.DEBUG) intent.getStringExtra("test_url") else null
			webView.loadUrl(testUrl ?: START_URL)
		}
		else webView.restoreState(savedInstanceState)

		val src = WebViewFrameSource(webView)
		source = src
		translator = SubtitleTranslator(
			src,
			output = { text -> showSubtitle(text) },
			debug = if(prefs.debug) { line -> debugText.text = line } else null,
			claude = ClaudeTranslator.fromPreferences(prefs),
			slangEnabled = prefs.slangEnabled).also { it.start() }
		debugText.visibility = if(prefs.debug) View.VISIBLE else View.GONE

		onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true)
		{
			override fun handleOnBackPressed()
			{
				when
				{
					dimOverlay.visibility == View.VISIBLE -> setDim(false)
					customView != null -> hideCustomView()
					webView.canGoBack() -> webView.goBack()
					else -> finish()
				}
			}
		})
	}

	@SuppressLint("SetJavaScriptEnabled")
	private fun setupWebView()
	{
		val s = webView.settings
		s.javaScriptEnabled = true
		s.domStorageEnabled = true
		s.databaseEnabled = true
		s.mediaPlaybackRequiresUserGesture = false
		s.loadWithOverviewMode = true
		s.useWideViewPort = true
		s.setSupportMultipleWindows(false)
		s.javaScriptCanOpenWindowsAutomatically = true
		s.userAgentString = userAgent(s)
		val cookies = CookieManager.getInstance()
		cookies.setAcceptCookie(true)
		cookies.setAcceptThirdPartyCookies(webView, true)

		webView.webViewClient = object : WebViewClient()
		{
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean
			{
				val scheme = request.url.scheme ?: return true
				// sign-in and the player stay inside; app links (intent://, ms-…) are ignored
				return scheme != "http" && scheme != "https"
			}

			override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?)
			{
				if(prefs.virtualGamepad) view?.evaluateJavascript(GAMEPAD_JS, null)
			}

			override fun onPageFinished(view: WebView?, url: String?)
			{
				if(prefs.virtualGamepad) view?.evaluateJavascript(GAMEPAD_JS, null)
				CookieManager.getInstance().flush()
			}

			override fun onReceivedError(view: WebView?, request: WebResourceRequest, error: WebResourceError?)
			{
				if(request.isForMainFrame)
					Toast.makeText(this@XboxActivity, R.string.xbox_net_error, Toast.LENGTH_LONG).show()
			}
		}

		webView.webChromeClient = object : WebChromeClient()
		{
			// microphone / camera are never needed: the sound and the game are on the TV
			override fun onPermissionRequest(request: PermissionRequest) = request.deny()

			override fun onShowCustomView(view: View, callback: CustomViewCallback)
			{
				hideCustomView()
				customView = view
				customViewCallback = callback
				fullscreenContainer.addView(view, FrameLayout.LayoutParams(-1, -1))
				fullscreenContainer.visibility = View.VISIBLE
			}

			override fun onHideCustomView() = hideCustomView()
		}
	}

	/** The site serves its full player to desktop browsers; the in-app browser can say it is Edge. */
	private fun userAgent(s: WebSettings): String
	{
		val default = WebSettings.getDefaultUserAgent(this)
		if(!prefs.desktopSite) return default.replace("; wv", "")
		val chrome = Regex("Chrome/([\\d.]+)").find(default)?.groupValues?.get(1) ?: "120.0.0.0"
		return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
			"Chrome/$chrome Safari/537.36 Edg/$chrome"
	}

	private fun hideCustomView()
	{
		val v = customView ?: return
		fullscreenContainer.removeView(v)
		fullscreenContainer.visibility = View.GONE
		customView = null
		customViewCallback?.onCustomViewHidden()
		customViewCallback = null
	}

	private fun setDim(dim: Boolean)
	{
		dimOverlay.visibility = if(dim) View.VISIBLE else View.GONE
		val lp = window.attributes
		lp.screenBrightness = if(dim) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
		window.attributes = lp
	}

	private fun showSubtitle(text: String?)
	{
		SubtitleHub.setSubtitle(text)
		previewText.text = text ?: ""
		previewText.visibility = if(text.isNullOrBlank()) View.GONE else View.VISIBLE
	}

	private fun updateStatus()
	{
		val video = source?.videoFound == true
		val tvs = SubtitleHub.connectedTvs()
		SubtitleHub.setStatus(getString(if(video) R.string.tv_status_running else R.string.tv_status_xbox_login))
		val tvPart = if(tvs.isEmpty()) getString(R.string.xbox_tv_none) else tvs.joinToString(", ")
		statusText.text = if(video) getString(R.string.xbox_running, tvPart) else getString(R.string.xbox_waiting_video)
		val color = when
		{
			video && tvs.isNotEmpty() -> R.color.at_green
			video -> R.color.at_amber
			else -> R.color.at_text_secondary
		}
		statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, color))
	}

	override fun onResume()
	{
		super.onResume()
		(application as App).server.start()
		pairing.resume()
		webView.onResume()
		handler.post(ticker)
	}

	override fun onPause()
	{
		super.onPause()
		pairing.pause()
		handler.removeCallbacks(ticker)
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		webView.saveState(outState)
	}

	override fun onDestroy()
	{
		handler.removeCallbacks(ticker)
		translator?.release()
		translator = null
		source?.release()
		SubtitleHub.setSubtitle(null)
		SubtitleHub.setStatus(getString(R.string.tv_status_idle))
		webView.destroy()
		super.onDestroy()
	}
}
