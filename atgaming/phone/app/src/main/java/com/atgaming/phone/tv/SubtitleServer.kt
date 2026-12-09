package com.atgaming.phone.tv

import android.util.Log
import com.atgaming.phone.Prefs
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Tiny HTTP server the TV app talks to on the home Wi-Fi.
 *  GET /hello?id=&name=   -> {"app":"at-gaming","status":"approved|pending|denied","phone":"..."}
 *  GET /sub?id=&since=N   -> long poll: answers as soon as the subtitle changes (or after 15 s)
 *  GET /tv               -> the Android TV app (APK), so the TV can download it by typing a short address
 * The TV finds the phone by trying this port on every address of its own network.
 */
class SubtitleServer(private val prefs: Prefs)
{
	companion object
	{
		const val PORT = 47820
		private const val TAG = "SubtitleServer"
		private const val POLL_MS = 15_000L

		/** The phone's Wi-Fi address (for the settings screen), or null. */
		fun localAddress(): String? = try
		{
			NetworkInterface.getNetworkInterfaces().toList()
				.filter { it.isUp && !it.isLoopback }
				.flatMap { it.inetAddresses.toList() }
				.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
				?.hostAddress
		}
		catch(e: Exception) { null }
	}

	/** Opens the bundled Android TV app, or null when this build has none. */
	@Volatile var tvApk: (() -> java.io.InputStream?)? = null

	@Volatile private var socket: ServerSocket? = null
	private val pool = Executors.newCachedThreadPool { r -> Thread(r, "tv-http").apply { isDaemon = true } }

	fun start()
	{
		if(socket != null) return
		Thread({
			try
			{
				val s = ServerSocket(PORT, 50, InetAddress.getByName("0.0.0.0"))
				s.reuseAddress = true
				socket = s
				while(!s.isClosed)
				{
					val c = try { s.accept() } catch(e: Exception) { break }
					pool.execute { handle(c) }
				}
			}
			catch(e: Exception)
			{
				Log.e(TAG, "Server failed", e)
				socket = null
			}
		}, "tv-server").apply { isDaemon = true }.start()
	}

	fun stop()
	{
		try { socket?.close() } catch(_: Exception) {}
		socket = null
	}

	private fun handle(c: Socket)
	{
		c.use { sock ->
			try
			{
				sock.soTimeout = 5000
				val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
				val requestLine = reader.readLine() ?: return
				while(true) { val h = reader.readLine() ?: break; if(h.isEmpty()) break }
				val parts = requestLine.split(' ')
				if(parts.size < 2) return
				val method = parts[0]
				val target = parts[1]
				val path = target.substringBefore('?')
				val query = parseQuery(target.substringAfter('?', ""))
				if(method == "OPTIONS") { respond(sock, 204, null); return }
				when(path)
				{
					"/hello" -> hello(sock, query)
					"/sub" -> sub(sock, query)
					"/tv", "/tv.apk", "/tv/" -> sendApk(sock)
					else -> respond(sock, 404, JSONObject().put("error", "not_found"))
				}
			}
			catch(e: Exception)
			{
				Log.d(TAG, "Request failed: ${e.message}")
			}
		}
	}

	private fun hello(sock: Socket, q: Map<String, String>)
	{
		val id = q["id"].orEmpty().take(64)
		if(id.isEmpty()) { respond(sock, 400, JSONObject().put("error", "id")); return }
		val status = SubtitleHub.hello(id, q["name"].orEmpty().take(40).ifEmpty { "Samsung TV" })
		respond(sock, 200, JSONObject()
			.put("app", "at-gaming")
			.put("status", status)
			.put("phone", android.os.Build.MODEL))
	}

	private fun sub(sock: Socket, q: Map<String, String>)
	{
		val id = q["id"].orEmpty()
		if(!SubtitleHub.isApproved(id))
		{
			respond(sock, 403, JSONObject().put("status", if(SubtitleHub.isDenied(id)) "denied" else "pending"))
			return
		}
		SubtitleHub.seen(id)
		val since = q["since"]?.toLongOrNull() ?: -1L
		sock.soTimeout = 0
		SubtitleHub.waitFor(since, POLL_MS)
		SubtitleHub.seen(id)
		respond(sock, 200, JSONObject()
			.put("seq", SubtitleHub.seq)
			.put("text", SubtitleHub.text ?: "")
			.put("status", SubtitleHub.status)
			.put("size", prefs.tvTextSize)
			.put("bottom", prefs.tvBottom)
			.put("background", prefs.tvBackground))
	}

	private fun sendApk(sock: Socket)
	{
		val input = try { tvApk?.invoke() } catch(_: Exception) { null }
		if(input == null) { respond(sock, 404, JSONObject().put("error", "no_tv_app")); return }
		input.use { src ->
			val bytes = src.readBytes()
			sock.soTimeout = 0
			val head = "HTTP/1.1 200 OK\r\n" +
				"Content-Type: application/vnd.android.package-archive\r\n" +
				"Content-Disposition: attachment; filename=\"AT-gaming-TV.apk\"\r\n" +
				"Content-Length: ${bytes.size}\r\n" +
				"Cache-Control: no-store\r\n" +
				"Connection: close\r\n\r\n"
			val out = sock.getOutputStream()
			out.write(head.toByteArray(Charsets.US_ASCII))
			out.write(bytes)
			out.flush()
		}
	}

	private fun respond(sock: Socket, code: Int, body: JSONObject?)
	{
		val bytes = (body?.toString() ?: "").toByteArray(Charsets.UTF_8)
		val reason = when(code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 403 -> "Forbidden"; else -> "Not Found" }
		val head = "HTTP/1.1 $code $reason\r\n" +
			"Content-Type: application/json; charset=utf-8\r\n" +
			"Content-Length: ${bytes.size}\r\n" +
			"Access-Control-Allow-Origin: *\r\n" +
			"Access-Control-Allow-Methods: GET, OPTIONS\r\n" +
			"Cache-Control: no-store\r\n" +
			"Connection: close\r\n\r\n"
		val out = sock.getOutputStream()
		out.write(head.toByteArray(Charsets.US_ASCII))
		out.write(bytes)
		out.flush()
	}

	private fun parseQuery(q: String): Map<String, String> =
		q.split('&').filter { it.contains('=') }.associate {
			val k = it.substringBefore('=')
			val v = it.substringAfter('=')
			URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
		}
}
