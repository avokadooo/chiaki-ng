package com.atgaming.tv

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Finds the AT-gaming phone on the home Wi-Fi, asks it once to allow this TV,
 * then long-polls it for the current subtitle. Same protocol as the Samsung TV app.
 */
class PhoneLink(context: Context, private val listener: Listener)
{
	companion object
	{
		const val PORT = 47820
		private const val SCAN_TIMEOUT = 1500
		private const val POLL_TIMEOUT = 25_000
		// common Israeli home networks, used only if the TV's own address is unknown
		private val FALLBACK = listOf("10.0.0", "192.168.1", "192.168.0", "10.100.102", "192.168.2", "10.0.1")

		fun ownAddress(): String? = try
		{
			NetworkInterface.getNetworkInterfaces().toList()
				.filter { it.isUp && !it.isLoopback }
				.flatMap { it.inetAddresses.toList() }
				.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
		}
		catch(_: Exception) { null }
	}

	enum class Kind { WAIT, OK, BAD }

	data class Subtitle(val text: String, val status: String, val size: Int, val bottom: Int, val boxed: Boolean)

	interface Listener
	{
		fun onPhone(kind: Kind, title: String, hint: String)
		fun onSubtitle(sub: Subtitle)
	}

	private val app = context.applicationContext
	private val prefs = app.getSharedPreferences("link", Context.MODE_PRIVATE)
	private val main = Handler(Looper.getMainLooper())
	private val id: String = prefs.getString("id", null) ?: ("tv-" + (1..16).joinToString("") { "0123456789abcdef".random().toString() })
		.also { prefs.edit().putString("id", it).apply() }
	private val name = (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL).take(40)
	@Volatile private var running = false
	private var thread: Thread? = null
	private val scanPool = AtomicReference<java.util.concurrent.ExecutorService?>(null)

	val phoneName: String get() = prefs.getString("phone_name", "") ?: ""

	fun start()
	{
		if(running) return
		running = true
		thread = Thread({ loop() }, "phone-link").apply { isDaemon = true; start() }
	}

	fun stop()
	{
		running = false
		thread?.interrupt()
		scanPool.get()?.shutdownNow()
	}

	private fun post(kind: Kind, title: Int, hint: Int, vararg args: Any) = main.post {
		if(running) listener.onPhone(kind, app.getString(title, *args), if(hint == 0) "" else app.getString(hint, *args))
	}

	private fun loop()
	{
		while(running)
		{
			try { session() }
			catch(_: InterruptedException) { return }
			catch(_: Exception) {}
			if(running) try { Thread.sleep(2000) } catch(_: InterruptedException) { return }
		}
	}

	/** One connection: find the phone, wait for approval, then poll until it goes away. */
	private fun session()
	{
		post(Kind.WAIT, R.string.phone_searching, R.string.phone_searching_hint)
		var ip = prefs.getString("phone", null)
		var hello = ip?.let { hello(it, SCAN_TIMEOUT) }
		if(hello == null)
		{
			val found = scan() ?: run {
				post(Kind.BAD, R.string.phone_not_found, R.string.phone_not_found_hint)
				Thread.sleep(3000)
				return
			}
			ip = found.first
			hello = found.second
		}
		prefs.edit().putString("phone", ip).putString("phone_name", hello.optString("phone", "")).apply()
		val phone = hello.optString("phone", "").ifEmpty { app.getString(R.string.phone_default_name) }

		// approval
		var status = hello.optString("status")
		while(running && status != "approved")
		{
			if(status == "denied") { post(Kind.BAD, R.string.phone_denied, R.string.phone_denied_hint, phone); Thread.sleep(5000) }
			else { post(Kind.WAIT, R.string.phone_approve, R.string.phone_approve_hint, phone); Thread.sleep(2000) }
			status = hello(ip!!, 4000)?.optString("status") ?: return
		}
		post(Kind.OK, R.string.phone_connected, 0, phone)

		var seq = -1L
		var failures = 0
		while(running)
		{
			val (code, body) = get(ip!!, "/sub?id=${enc(id)}&since=$seq", POLL_TIMEOUT)
			when
			{
				code == 200 && body != null ->
				{
					failures = 0
					seq = body.optLong("seq", seq)
					val sub = Subtitle(body.optString("text"), body.optString("status"), body.optInt("size", 48),
						body.optInt("bottom", 26), body.optBoolean("background", true))
					main.post { if(running) listener.onSubtitle(sub) }
				}
				code == 403 -> return
				else ->
				{
					failures++
					if(failures >= 3)
					{
						main.post { if(running) listener.onSubtitle(Subtitle("", "", 48, 26, true)) }
						post(Kind.BAD, R.string.phone_lost, R.string.phone_lost_hint)
						return
					}
					Thread.sleep(1000L * failures)
				}
			}
		}
	}

	private fun hello(ip: String, timeout: Int): JSONObject?
	{
		val (code, body) = get(ip, "/hello?id=${enc(id)}&name=${enc(name)}", timeout)
		return if(code == 200 && body?.optString("app") == "at-gaming") body else null
	}

	private fun scan(): Pair<String, JSONObject>?
	{
		val nets = ownAddress()?.let { listOf(it.substringBeforeLast('.')) } ?: FALLBACK
		val pool = Executors.newFixedThreadPool(48)
		scanPool.set(pool)
		val result = AtomicReference<Pair<String, JSONObject>?>(null)
		try
		{
			val jobs = nets.flatMap { net -> (1..254).map { "$net.$it" } }.map { ip ->
				pool.submit {
					if(result.get() == null) hello(ip, SCAN_TIMEOUT)?.let { result.compareAndSet(null, ip to it) }
				}
			}
			for(j in jobs) { if(result.get() != null || !running) break; try { j.get() } catch(_: Exception) {} }
		}
		finally { pool.shutdownNow() }
		return result.get()
	}

	private fun get(ip: String, path: String, timeout: Int): Pair<Int, JSONObject?> = try
	{
		val c = URL("http://$ip:$PORT$path").openConnection() as HttpURLConnection
		c.connectTimeout = minOf(timeout, 2000)
		c.readTimeout = timeout
		val code = c.responseCode
		val stream = if(code >= 400) c.errorStream else c.inputStream
		val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
		c.disconnect()
		code to (try { JSONObject(text) } catch(_: Exception) { null })
	}
	catch(_: Exception) { 0 to null }

	private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
