// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.regist

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Gets the PSN account id without hunting for it:
 * - scan the QR code with a phone, sign in on Sony's page there, copy the final address and paste it into the page, or
 * - type / paste the code (or the whole address) here with the remote.
 * The id is saved as soon as it arrives.
 */
class PsnAccountActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_ACCOUNT_ID = "account_id"
		private const val PORT = 47830
	}

	private val main = Handler(Looper.getMainLooper())
	private lateinit var status: TextView
	private lateinit var input: EditText
	private var server: ServerSocket? = null
	@Volatile private var busy = false
	@Volatile private var doneId: String? = null
	@Volatile private var lastError: String? = null

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(com.metallic.chiaki.common.HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		val ip = localIp()
		val url = ip?.let { "http://$it:$PORT/" }

		val portrait = resources.displayMetrics.heightPixels > resources.displayMetrics.widthPixels
		val root = LinearLayout(this).apply {
			orientation = if(portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
			layoutDirection = View.LAYOUT_DIRECTION_RTL
			setBackgroundColor(Color.rgb(0x0B, 0x0D, 0x14))
			setPadding(dp(if(portrait) 16 else 32), dp(24), dp(if(portrait) 16 else 32), dp(24))
			gravity = Gravity.CENTER_VERTICAL
		}

		// steps + manual entry
		val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
		col.addView(text("חיבור לחשבון PlayStation", 26f, Color.WHITE, bold = true))
		col.addView(text("בלי לחפש את ה-Account ID: מתחברים בדף של Sony, והאפליקציה מוצאת אותו לבד.", 15f, GREY), lp(top = 6))
		col.addView(text("1. סרוק את הברקוד בטלפון (אותה רשת Wi-Fi).\n" +
			"2. בדף שנפתח: \"התחברות ל-Sony\" והתחבר.\n" +
			"3. בסוף ההתחברות העתק את הכתובת מלמעלה (מתחילה ב-remoteplay.dl.playstation.net) והדבק אותה בדף הראשון.",
			16f, Color.WHITE), lp(top = 16))
		col.addView(text("או: הקלד כאן את הקוד (מה שמופיע אחרי code= בכתובת), או הדבק את כל הכתובת:", 15f, GREY), lp(top = 18))
		input = EditText(this).apply {
			inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
			setSingleLine()
			textDirection = View.TEXT_DIRECTION_LTR
			setTextColor(Color.WHITE)
			setHintTextColor(GREY)
			hint = "code=…"
			imeOptions = EditorInfo.IME_ACTION_DONE
			setOnEditorActionListener { _, _, _ -> submit(text.toString()); true }
		}
		col.addView(input, lp(top = 4))
		col.addView(Button(this).apply {
			text = "אישור"
			setOnClickListener { submit(input.text.toString()) }
		}, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
		status = text("", 16f, CYAN, bold = true)
		col.addView(status, lp(top = 14))
		val scroll = ScrollView(this).apply { addView(col) }

		// QR
		val qrCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
		if(url != null)
		{
			qrCol.addView(ImageView(this).apply { setImageBitmap(qr(url, dp(240))) }, LinearLayout.LayoutParams(dp(240), dp(240)))
			qrCol.addView(text(url, 15f, Color.WHITE, center = true).apply { textDirection = View.TEXT_DIRECTION_LTR }, lp(top = 8))
		}
		else qrCol.addView(text("אין חיבור לרשת. אפשר רק להקליד את הקוד.", 15f, AMBER, center = true))
		if(portrait)
		{
			root.addView(qrCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
			root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
		}
		else
		{
			root.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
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

	// ---------------------------------------------------------------- code → account id

	private fun submit(raw: String)
	{
		val code = PsnAuth.extractCode(raw)
		if(code == null) { setStatus(BAD_INPUT, AMBER); return }
		exchange(code)
	}

	/** Returns false if a request is already running. */
	private fun exchange(code: String): Boolean
	{
		synchronized(this) { if(busy || doneId != null) return false; busy = true }
		lastError = null
		main.post { setStatus("מתחבר ל-Sony…", CYAN) }
		thread(name = "psn-account") {
			val id = try { PsnAuth.fetchAccountId(code) } catch(e: Exception) { null }
			busy = false
			if(id == null)
			{
				lastError = "הקוד לא התקבל. הוא חד-פעמי ותקף זמן קצר: התחבר שוב בדף של Sony והדבק מיד."
				main.post { setStatus(lastError!!, AMBER) }
			}
			else
			{
				PsnAuth.saveAccountId(this, id)
				doneId = id
				main.post {
					setStatus("מחובר ✓  Account ID: $id", GREEN)
					main.postDelayed({
						setResult(Activity.RESULT_OK, intent.putExtra(EXTRA_ACCOUNT_ID, id))
						finish()
					}, 1800)
				}
			}
		}
		return true
	}

	private fun setStatus(s: String, color: Int) { status.text = s; status.setTextColor(color) }

	// ---------------------------------------------------------------- the page the phone opens

	private fun startServer()
	{
		thread(name = "psn-page", isDaemon = true) {
			val ss = try { ServerSocket(PORT) } catch(_: Exception) { null } ?: return@thread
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
		when
		{
			method == "POST" && path.startsWith("/code") ->
			{
				val buf = CharArray(length.coerceIn(0, 8192))
				var read = 0
				while(read < buf.size) { val n = r.read(buf, read, buf.size - read); if(n < 0) break; read += n }
				val body = String(buf, 0, read)
				val value = URLDecoder.decode(body.substringAfter("value=", body), "UTF-8")
				val code = PsnAuth.extractCode(value)
				if(code == null) { respond(s, 400, "text/plain", BAD_INPUT); return }
				main.post { input.setText(value) }
				if(!exchange(code)) { respond(s, 409, "text/plain", "כבר מתחבר…"); return }
				// wait for the answer so the phone can show it
				for(i in 0 until 300) { if(!busy) break; Thread.sleep(100) }
				val id = doneId
				if(id != null) respond(s, 200, "text/plain", "מחובר ✓ אפשר לחזור לטלוויזיה.")
				else respond(s, 502, "text/plain", lastError ?: "לא הצליח, נסה שוב.")
			}
			else -> respond(s, 200, "text/html; charset=utf-8", page())
		}
	}

	private fun respond(s: Socket, code: Int, type: String, body: String)
	{
		val b = body.toByteArray(Charsets.UTF_8)
		val head = "HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
		s.getOutputStream().apply { write(head.toByteArray()); write(b); flush() }
	}

	private fun page(): String = """<!doctype html><html lang="he" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>חיבור PlayStation</title>
<style>
body{font-family:system-ui,sans-serif;background:#0b0d14;color:#fff;margin:0;padding:20px;line-height:1.5}
h1{font-size:22px;margin:0 0 6px}p{color:#b8bdd0;margin:6px 0}
.step{background:#151927;border-radius:14px;padding:14px;margin:14px 0}
.n{display:inline-block;width:26px;height:26px;border-radius:50%;background:linear-gradient(135deg,#7c4dff,#00e5ff);text-align:center;font-weight:700;margin-left:8px}
a.btn,button{display:block;width:100%;box-sizing:border-box;padding:14px;border:0;border-radius:12px;font-size:17px;font-weight:700;text-align:center;text-decoration:none;color:#fff;background:linear-gradient(135deg,#7c4dff,#00e5ff);margin-top:10px}
textarea{width:100%;box-sizing:border-box;min-height:90px;border-radius:12px;border:1px solid #333a52;background:#0f1320;color:#fff;font-size:14px;padding:10px;direction:ltr}
code{direction:ltr;unicode-bidi:embed;color:#00e5ff;word-break:break-all}
#st{font-weight:700;margin-top:12px}
</style></head><body>
<h1>חיבור לחשבון PlayStation</h1>
<p>הסיסמה נכתבת רק בדף של Sony. הטלוויזיה מקבלת רק קוד חד-פעמי.</p>
<div class="step"><span class="n">1</span>התחבר בדף של Sony (ייפתח בלשונית חדשה):
<a class="btn" href="${PsnAuth.LOGIN_URL.replace("&", "&amp;")}" target="_blank" rel="noopener">התחברות ל-Sony</a></div>
<div class="step"><span class="n">2</span>בסוף ההתחברות תגיע לכתובת שמתחילה ב-<br><code>remoteplay.dl.playstation.net/remoteplay/redirect?code=…</code><br>
הדף עצמו יכול להיות ריק, זה בסדר. לחץ על שורת הכתובת למעלה, העתק אותה, וחזור ללשונית הזו.</div>
<div class="step"><span class="n">3</span>הדבק כאן ולחץ שליחה:
<textarea id="v" placeholder="https://remoteplay.dl.playstation.net/remoteplay/redirect?code=..."></textarea>
<button id="go">שליחה לטלוויזיה</button><div id="st"></div></div>
<script>
document.getElementById('go').onclick=function(){
  var v=document.getElementById('v').value.trim(),st=document.getElementById('st');
  if(!v){st.style.color='#ffb020';st.textContent='הדבק קודם את הכתובת';return;}
  st.style.color='#00e5ff';st.textContent='שולח…';
  fetch('/code',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'value='+encodeURIComponent(v)})
   .then(function(r){return r.text().then(function(t){st.style.color=r.ok?'#22c55e':'#ffb020';st.textContent=t;});})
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
	private val BAD_INPUT = "לא נמצא קוד. צריך את הכתובת המלאה שמתחילה ב-remoteplay.dl.playstation.net ומכילה code=, או רק את הקוד."
}
