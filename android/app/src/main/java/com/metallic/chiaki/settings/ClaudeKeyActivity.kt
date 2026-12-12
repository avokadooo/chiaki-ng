// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.stream.ClaudeTranslator
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * The Claude API key is long: instead of typing it with the remote, the TV shows a QR code for a small page it
 * serves on the home network; the key is pasted there on the phone. The address carries a random one-time token,
 * so other devices on the network cannot send a key. The key is checked with one tiny request, then saved and
 * Claude is chosen as the translation engine.
 */
class ClaudeKeyActivity : AppCompatActivity()
{
	companion object
	{
		private const val PORT = 47831
	}

	private val main = Handler(Looper.getMainLooper())
	private lateinit var status: TextView
	private var server: ServerSocket? = null
	private val token = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	@Volatile private var busy = false
	@Volatile private var done = false

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(com.metallic.chiaki.common.HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val url = localIp()?.let { "http://$it:$PORT/$token" }

		val portrait = resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels
		val root = LinearLayout(this).apply {
			orientation = if(portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
			layoutDirection = View.LAYOUT_DIRECTION_RTL
			setBackgroundColor(Color.rgb(0x0B, 0x0D, 0x14))
			setPadding(dp(if(portrait) 16 else 32), dp(24), dp(if(portrait) 16 else 32), dp(24))
			gravity = Gravity.CENTER_VERTICAL
		}
		val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
		col.addView(text("מפתח Claude מהטלפון", 26f, Color.WHITE, bold = true))
		col.addView(text("בלי להקליד עם השלט: מדביקים את המפתח בטלפון והוא מגיע לטלוויזיה.", 15f, GREY), lp(top = 6))
		col.addView(text("1. העתק בטלפון את המפתח (מתחיל ב-sk-ant-).\n" +
			"2. סרוק את הברקוד (הטלפון צריך להיות באותה רשת Wi-Fi).\n" +
			"3. בדף שנפתח: הדבק ולחץ \"שליחה לטלוויזיה\".", 16f, Color.WHITE), lp(top = 16))
		val current = Preferences(this).claudeApiKey
		col.addView(text(if(current.isBlank()) "כרגע: אין מפתח" else "כרגע: יש מפתח (…${current.takeLast(4)}). מפתח חדש יחליף אותו.", 15f, GREY), lp(top = 14))
		status = text("", 17f, CYAN, bold = true)
		col.addView(status, lp(top = 14))

		val qrCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
		if(url != null)
		{
			qrCol.addView(ImageView(this).apply { setImageBitmap(qr(url, dp(240))) }, LinearLayout.LayoutParams(dp(240), dp(240)))
			qrCol.addView(text(url, 14f, Color.WHITE, center = true).apply { textDirection = View.TEXT_DIRECTION_LTR }, lp(top = 8))
		}
		else qrCol.addView(text("אין חיבור לרשת. חבר את הטלוויזיה ל-Wi-Fi ונסה שוב.", 15f, AMBER, center = true))

		if(portrait)
		{
			root.addView(qrCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
			root.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
		}
		else
		{
			root.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
			root.addView(qrCol, LinearLayout.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(24) })
		}
		setContentView(root)
		if(url != null) startServer()
	}

	override fun onDestroy()
	{
		try { server?.close() } catch(_: Exception) {}
		super.onDestroy()
	}

	// ---------------------------------------------------------------- key

	/** Checks the key with one tiny request; returns null when it works, else what went wrong (Hebrew). */
	private fun check(key: String): String?
	{
		val claude = try { ClaudeTranslator(key) } catch(e: Exception) { return "לא הצליח לבדוק את המפתח" }
		val lock = Object()
		var answer: String? = null
		var returned = false
		claude.translate("Hello", emptyList()) { he -> synchronized(lock) { answer = he; returned = true; lock.notifyAll() } }
		synchronized(lock) { val end = System.currentTimeMillis() + 20000; while(!returned && System.currentTimeMillis() < end) lock.wait(1000) }
		val reason = claude.disabledReason
		claude.release()
		return when
		{
			reason != null -> reason
			!returned -> "Claude לא ענה. בדוק שיש לטלוויזיה אינטרנט ונסה שוב."
			answer == null -> "Claude לא ענה. בדוק שיש לטלוויזיה אינטרנט ונסה שוב."
			else -> null
		}
	}

	private fun accept(raw: String): Pair<Int, String>
	{
		val key = raw.trim().filterNot { it.isWhitespace() }
		if(!key.startsWith("sk-ant-") || key.length < 40) return 400 to "זה לא נראה כמו מפתח Claude. הוא מתחיל ב-sk-ant- וארוך."
		synchronized(this) { if(busy) return 409 to "כבר בודק מפתח…"; busy = true }
		main.post { setStatus("בודק את המפתח מול Claude…", CYAN) }
		val problem = try { check(key) } finally { busy = false }
		if(problem != null)
		{
			main.post { setStatus(problem, AMBER) }
			return 400 to problem
		}
		Preferences(this).apply {
			claudeApiKey = key
			translationEngine = "claude"
		}
		done = true
		main.post {
			setStatus("המפתח נשמר ✓  מנוע התרגום: Claude", GREEN)
			main.postDelayed({ finish() }, 2500)
		}
		return 200 to "המפתח נשמר בטלוויזיה ✓ ומנוע התרגום הוא עכשיו Claude. אפשר לסגור את הדף."
	}

	private fun setStatus(s: String, color: Int) { status.text = s; status.setTextColor(color) }

	// ---------------------------------------------------------------- the page on the phone

	private fun startServer()
	{
		thread(name = "claude-key-page", isDaemon = true) {
			val ss = try { ServerSocket(PORT) } catch(_: Exception) { null } ?: run {
				main.post { setStatus("לא הצלחתי לפתוח את הדף ברשת. סגור ופתח שוב את המסך.", AMBER) }
				return@thread
			}
			server = ss
			while(!ss.isClosed)
			{
				val s = try { ss.accept() } catch(_: Exception) { break }
				thread(isDaemon = true) { try { handle(s) } catch(_: Exception) {} finally { try { s.close() } catch(_: Exception) {} } }
			}
		}
	}

	private fun handle(s: Socket)
	{
		s.soTimeout = 15000
		val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
		val first = r.readLine() ?: return
		var length = 0
		while(true)
		{
			val h = r.readLine() ?: break
			if(h.isEmpty()) break
			if(h.startsWith("Content-Length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
		}
		val parts = first.split(' ')
		val method = parts.getOrNull(0) ?: ""
		val path = parts.getOrNull(1) ?: "/"
		// only someone who scanned this screen's code knows the token
		if(!path.startsWith("/$token")) { respond(s, 404, "text/plain", "לא נמצא. סרוק שוב את הברקוד שבטלוויזיה."); return }
		if(method == "POST")
		{
			val buf = CharArray(length.coerceIn(0, 4096))
			var read = 0
			while(read < buf.size) { val n = r.read(buf, read, buf.size - read); if(n < 0) break; read += n }
			val body = String(buf, 0, read)
			val value = URLDecoder.decode(body.substringAfter("key=", body), "UTF-8")
			val (code, msg) = accept(value)
			respond(s, code, "text/plain", msg)
		}
		else respond(s, 200, "text/html", page())
	}

	private fun respond(s: Socket, code: Int, type: String, body: String)
	{
		val b = body.toByteArray(Charsets.UTF_8)
		val head = "HTTP/1.1 $code OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
		s.getOutputStream().apply { write(head.toByteArray()); write(b); flush() }
	}

	private fun page(): String = """<!doctype html><html lang="he" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>מפתח Claude לטלוויזיה</title>
<style>
body{font-family:system-ui,sans-serif;background:#0b0d14;color:#fff;margin:0;padding:20px;line-height:1.5}
h1{font-size:22px;margin:0 0 6px}p{color:#b8bdd0;margin:6px 0}
textarea{width:100%;box-sizing:border-box;min-height:110px;border-radius:12px;border:1px solid #333a52;background:#0f1320;color:#fff;font-size:15px;padding:10px;direction:ltr;margin-top:12px}
button{display:block;width:100%;padding:14px;border:0;border-radius:12px;font-size:17px;font-weight:700;color:#fff;background:linear-gradient(135deg,#7c4dff,#00e5ff);margin-top:12px}
#st{font-weight:700;margin-top:14px}
</style></head><body>
<h1>מפתח Claude לטלוויזיה</h1>
<p>הדבק את המפתח (מתחיל ב-<span dir="ltr">sk-ant-</span>). הוא נשלח רק לטלוויזיה שלך ברשת הביתית ונשמר רק בה.</p>
<textarea id="k" placeholder="sk-ant-..." autocomplete="off" autocapitalize="off" spellcheck="false"></textarea>
<button id="go">שליחה לטלוויזיה</button><div id="st"></div>
<script>
document.getElementById('go').onclick=function(){
  var v=document.getElementById('k').value.trim(),st=document.getElementById('st');
  if(!v){st.style.color='#ffb020';st.textContent='הדבק קודם את המפתח';return;}
  st.style.color='#00e5ff';st.textContent='שולח ובודק מול Claude…';
  fetch(location.pathname,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'key='+encodeURIComponent(v)})
   .then(function(r){return r.text().then(function(t){st.style.color=r.ok?'#22c55e':'#ffb020';st.textContent=t;if(r.ok)document.getElementById('k').value='';});})
   .catch(function(){st.style.color='#ffb020';st.textContent='אין חיבור לטלוויזיה. בדוק שהטלפון באותה רשת Wi-Fi.';});
};
</script></body></html>"""

	// ---------------------------------------------------------------- helpers

	private fun localIp(): String? = try
	{
		NetworkInterface.getNetworkInterfaces().toList()
			.filter { it.isUp && !it.isLoopback }
			.flatMap { it.inetAddresses.toList() }
			.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
	}
	catch(_: Exception) { null }

	private fun qr(text: String, size: Int): Bitmap
	{
		val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
		val px = IntArray(size * size) { i -> if(m.get(i % size, i / size)) Color.BLACK else Color.WHITE }
		return Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
	}

	private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
	private fun lp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

	private fun text(s: String, size: Float, color: Int, bold: Boolean = false, center: Boolean = false) = TextView(this).apply {
		text = s
		textSize = size
		setTextColor(color)
		setLineSpacing(0f, 1.2f)
		textDirection = View.TEXT_DIRECTION_RTL
		if(center) gravity = Gravity.CENTER_HORIZONTAL
		if(bold) typeface = Typeface.DEFAULT_BOLD
	}

	private val GREY = Color.rgb(0xB8, 0xBD, 0xD0)
	private val CYAN = Color.rgb(0x00, 0xE5, 0xFF)
	private val AMBER = Color.rgb(0xFF, 0xB0, 0x20)
	private val GREEN = Color.rgb(0x22, 0xC5, 0x5E)
}
