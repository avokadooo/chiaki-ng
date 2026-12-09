package com.atgaming.phone.ps

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.atgaming.phone.HebrewLocale
import com.atgaming.phone.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * Sign-in on Sony's own page, only to learn the PSN account id that Remote Play needs.
 * The password is typed on Sony's page; the app only receives a one-time code and keeps nothing but the account id.
 */
class PsnLoginActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_ACCOUNT_ID = "account_id"
		private const val TAG = "PsnLogin"
		private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
		private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
		private const val REDIRECT = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
		private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
		private const val SCOPE = "psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"
		private val LOGIN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize?service_entity=urn:service-entity:psn" +
			"&response_type=code&client_id=$CLIENT_ID&redirect_uri=$REDIRECT&scope=${SCOPE.replace(" ", "%20")}" +
			"&request_locale=en_US&ui=pr&service_logo=ps&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&"

		/** 8-byte little-endian account id, base64, from the numeric PSN user id. */
		fun accountIdFromUserId(userId: String): String
		{
			var v = userId.trim().toULong()
			val b = ByteArray(8)
			for(i in 0 until 8) { b[i] = (v and 0xffUL).toByte(); v = v shr 8 }
			return Base64.encodeToString(b, Base64.NO_WRAP)
		}
	}

	private lateinit var web: WebView
	private lateinit var progress: ProgressBar
	private var done = false

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val root = FrameLayout(this)
		web = WebView(this)
		progress = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE }
		root.addView(web, FrameLayout.LayoutParams(-1, -1))
		root.addView(progress, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
		setContentView(root)

		// cookies are shared with the Xbox page, so they are left alone; prompt=always asks for the sign-in every time
		web.settings.javaScriptEnabled = true
		web.settings.domStorageEnabled = true
		web.webViewClient = object : WebViewClient()
		{
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = intercept(request.url)

			@Deprecated("Deprecated in Java")
			override fun shouldOverrideUrlLoading(view: WebView, url: String) = intercept(Uri.parse(url))

			override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError?)
			{
				if(request.isForMainFrame && !done) fail(R.string.xbox_net_error)
			}

			override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?)
			{
				if(url.startsWith(REDIRECT)) { view.stopLoading(); intercept(Uri.parse(url)) }
			}
		}
		web.loadUrl(LOGIN_URL)
	}

	private fun intercept(uri: Uri): Boolean
	{
		if(!uri.toString().startsWith(REDIRECT)) return false
		if(done) return true
		val code = uri.getQueryParameter("code")
		if(code.isNullOrEmpty())
		{
			fail()
			return true
		}
		done = true
		web.visibility = View.INVISIBLE
		progress.visibility = View.VISIBLE
		thread(name = "psn-token") {
			val id = try { fetchAccountId(code) } catch(e: Exception) { Log.w(TAG, "account id failed", e); null }
			runOnUiThread {
				if(id == null) fail()
				else { setResult(Activity.RESULT_OK, intent.putExtra(EXTRA_ACCOUNT_ID, id)); finish() }
			}
		}
		return true
	}

	private fun fail(message: Int = R.string.ps_login_failed)
	{
		Toast.makeText(this, message, Toast.LENGTH_LONG).show()
		setResult(Activity.RESULT_CANCELED)
		finish()
	}

	private fun fetchAccountId(code: String): String
	{
		val auth = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)
		val body = "grant_type=authorization_code&code=${URLEncoder.encode(code, "UTF-8")}&scope=$SCOPE&redirect_uri=$REDIRECT&"
		val token = JSONObject(http(TOKEN_URL, auth, body)).getString("access_token")
		val info = JSONObject(http("$TOKEN_URL/$token", auth, null))
		return accountIdFromUserId(info.getString("user_id"))
	}

	private fun http(url: String, auth: String, postBody: String?): String
	{
		val c = URL(url).openConnection() as HttpURLConnection
		c.connectTimeout = 15000
		c.readTimeout = 15000
		c.setRequestProperty("Authorization", auth)
		if(postBody != null)
		{
			c.requestMethod = "POST"
			c.doOutput = true
			c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
			c.outputStream.use { it.write(postBody.toByteArray()) }
		}
		else c.setRequestProperty("Accept", "application/json")
		val ok = c.responseCode in 200..299
		val text = (if(ok) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
		if(!ok) throw IllegalStateException("HTTP ${c.responseCode}")
		return text
	}

	override fun onDestroy()
	{
		web.destroy()
		super.onDestroy()
	}
}
