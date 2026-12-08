package com.atgaming.phone.tvinstall

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.atgaming.phone.HebrewLocale
import com.atgaming.phone.R
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Samsung account sign-in, only on Samsung's own page. The page hands the token to
 * http://localhost:4794/signin/callback (the address Samsung allows for the TV SDK),
 * which this screen listens on. The password never passes through the app.
 */
class SamsungLoginActivity : AppCompatActivity()
{
	companion object
	{
		private const val PORT = 4794
		private const val CLIENT_ID = "v285zxnl3h"
		private const val REDIRECT = "http://localhost:$PORT/signin/callback"
		const val EXTRA_TOKEN = "token"
		const val EXTRA_USER = "user"
		const val EXTRA_EMAIL = "email"

		fun account(data: Intent?): SamsungAccount?
		{
			val token = data?.getStringExtra(EXTRA_TOKEN) ?: return null
			return SamsungAccount(token, data.getStringExtra(EXTRA_USER) ?: return null, data.getStringExtra(EXTRA_EMAIL) ?: "")
		}
	}

	private lateinit var webView: WebView
	private lateinit var loading: ProgressBar
	private val servers = ArrayList<ServerSocket>()
	private val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	@Volatile private var done = false

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val root = LinearLayout(this).apply {
			orientation = LinearLayout.VERTICAL
			setBackgroundColor(getColor(R.color.at_bg))
		}
		val bar = TextView(this).apply {
			setText(R.string.setup_login_bar)
			setTextColor(getColor(R.color.at_text_secondary))
			textSize = 13f
			val p = (12 * resources.displayMetrics.density).toInt()
			setPadding(p, p, p, p)
			textDirection = View.TEXT_DIRECTION_RTL
		}
		root.addView(bar)
		val frame = FrameLayout(this)
		webView = WebView(this)
		loading = ProgressBar(this).apply { isIndeterminate = true }
		frame.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		frame.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER))
		root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
		setContentView(root)

		if(!startListening())
		{
			setResult(Activity.RESULT_CANCELED)
			finish()
			return
		}

		with(webView.settings) {
			javaScriptEnabled = true
			domStorageEnabled = true
			javaScriptCanOpenWindowsAutomatically = true
			setSupportMultipleWindows(true)
			mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
			userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
		}
		CookieManager.getInstance().setAcceptCookie(true)
		CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
		webView.webViewClient = object : WebViewClient()
		{
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean
			{
				val host = request.url.host ?: ""
				// Google sign-in refuses to run inside apps; keep the user on the Samsung form.
				return host == "accounts.google.com"
			}
			override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { loading.visibility = View.VISIBLE }
			override fun onPageFinished(view: WebView, url: String?) { loading.visibility = View.GONE }
		}
		webView.webChromeClient = object : WebChromeClient()
		{
			// Popups ("sign in with…") load in the same view.
			override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean
			{
				val child = WebView(this@SamsungLoginActivity)
				child.webViewClient = object : WebViewClient()
				{
					override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean
					{
						webView.loadUrl(request.url.toString())
						return true
					}
				}
				(resultMsg.obj as WebView.WebViewTransport).webView = child
				resultMsg.sendToTarget()
				return true
			}
		}
		val url = "https://account.samsung.com/accounts/be1dce529476c1a6d407c4c7578c31bd/signInGate?locale=&clientId=$CLIENT_ID" +
			"&redirect_uri=" + URLEncoder.encode(REDIRECT, "UTF-8") + "&state=$state&tokenType=TOKEN"
		webView.loadUrl(url)
	}

	@Deprecated("Deprecated in Java")
	override fun onBackPressed()
	{
		if(webView.canGoBack()) webView.goBack() else { setResult(Activity.RESULT_CANCELED); super.onBackPressed() }
	}

	override fun onDestroy()
	{
		servers.forEach { try { it.close() } catch(_: Exception) {} }
		webView.destroy()
		super.onDestroy()
	}

	/** Listens on 127.0.0.1 and ::1 – "localhost" may resolve to either. */
	private fun startListening(): Boolean
	{
		for(addr in listOf("127.0.0.1", "::1"))
		{
			try
			{
				val s = ServerSocket(PORT, 8, InetAddress.getByName(addr))
				servers.add(s)
				Thread { accept(s) }.apply { isDaemon = true }.start()
			}
			catch(_: Exception) {}
		}
		return servers.isNotEmpty()
	}

	private fun accept(server: ServerSocket)
	{
		while(!server.isClosed)
		{
			val c = try { server.accept() } catch(_: Exception) { return }
			Thread { handle(c) }.apply { isDaemon = true }.start()
		}
	}

	private fun handle(c: Socket) = c.use { sock ->
		sock.soTimeout = 15_000
		val input = BufferedInputStream(sock.getInputStream())
		val head = readHead(input)
		val first = head.lineSequence().firstOrNull() ?: ""
		val length = Regex("(?im)^content-length:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
		val body = ByteArray(length.coerceAtMost(1 shl 20))
		var n = 0
		while(n < body.size) { val r = input.read(body, n, body.size - n); if(r < 0) break; n += r }
		val query = first.substringAfter('?', "").substringBefore(' ')
		val form = parseForm(String(body, 0, n, Charsets.UTF_8)) + parseForm(query)
		val ok = first.contains("/signin/callback") && finishWith(form)
		val html = getString(if(ok) R.string.setup_login_page_ok else R.string.setup_login_page_wait)
		val page = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>" +
			"<body style='background:#0B0D14;color:#fff;font-family:sans-serif;text-align:center;padding-top:30vh' dir=rtl><h2>$html</h2>"
		val bytes = page.toByteArray(Charsets.UTF_8)
		sock.getOutputStream().apply {
			write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
			write(bytes)
			flush()
		}
	}

	private fun finishWith(form: Map<String, String>): Boolean
	{
		if(done) return true
		if(form["state"] != state) return false
		val code = form["code"] ?: return false
		val json = try { JSONObject(code) } catch(_: Exception) { return false }
		val token = json.optString("access_token")
		val user = json.optString("userId")
		if(token.isEmpty() || user.isEmpty()) return false
		done = true
		val email = json.optString("inputEmailID")
		runOnUiThread {
			setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_TOKEN, token).putExtra(EXTRA_USER, user).putExtra(EXTRA_EMAIL, email))
			webView.postDelayed({ finish() }, 600)
		}
		return true
	}

	private fun readHead(input: BufferedInputStream): String
	{
		val out = ByteArrayOutputStream()
		var last4 = 0
		while(out.size() < 65536)
		{
			val b = input.read()
			if(b < 0) break
			out.write(b)
			last4 = (last4 shl 8) or b
			if(last4 == 0x0D0A0D0A) break
		}
		return String(out.toByteArray(), Charsets.ISO_8859_1)
	}

	private fun parseForm(s: String): Map<String, String> =
		s.split('&').filter { it.contains('=') }.associate {
			URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
		}
}
