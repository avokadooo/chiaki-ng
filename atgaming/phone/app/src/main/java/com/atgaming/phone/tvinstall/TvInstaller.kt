package com.atgaming.phone.tvinstall

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** A Samsung TV seen on the network (REST info on port 8001). */
data class FoundTv(
	val ip: String,
	val name: String,
	val model: String,
	val developerMode: Boolean?,   // null = the TV did not say
	val developerIp: String?)

/** Finds Samsung TVs on the phone's /24 network and reads their developer-mode state. */
object TvFinder
{
	fun info(ip: String, timeoutMs: Int = 1500): FoundTv?
	{
		return try
		{
			val conn = URL("http://$ip:8001/api/v2/").openConnection() as HttpURLConnection
			conn.connectTimeout = timeoutMs
			conn.readTimeout = timeoutMs * 2
			val text = conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
			val json = org.json.JSONObject(text)
			val dev = json.optJSONObject("device") ?: org.json.JSONObject()
			val name = dev.optString("name").ifEmpty { json.optString("name") }.replace("[TV] ", "")
			val mode = dev.optString("developerMode", "")
			FoundTv(ip, name.ifEmpty { "Samsung TV" }, dev.optString("modelName"),
				if(mode.isEmpty()) null else mode == "1",
				dev.optString("developerIP", "").ifEmpty { null })
		}
		catch(_: Exception) { null }
	}

	/** Scans x.y.z.1-254 of [phoneIp]'s network; returns TVs as they are found. */
	fun scan(phoneIp: String, onFound: (FoundTv) -> Unit)
	{
		val prefix = phoneIp.substringBeforeLast('.')
		val pool = Executors.newFixedThreadPool(32)
		try
		{
			val jobs = ArrayList<Future<*>>()
			for(i in 1..254)
			{
				val ip = "$prefix.$i"
				if(ip == phoneIp) continue
				jobs.add(pool.submit {
					if(portOpen(ip, 8001, 700)) info(ip)?.let(onFound)
				})
			}
			for(j in jobs) try { j.get(20, TimeUnit.SECONDS) } catch(_: Exception) {}
		}
		finally { pool.shutdownNow() }
	}

	fun portOpen(ip: String, port: Int, timeoutMs: Int): Boolean = try
	{
		Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
		true
	}
	catch(_: Exception) { false }
}

/**
 * Installs the AT-gaming TV app on a Samsung TV in developer mode, straight from the phone:
 * read the TV's DUID → (Samsung certificates) → sign the bundled app → push → install → open.
 */
class TvInstaller(private val ip: String, private val sdbKey: java.io.File)
{
	companion object
	{
		const val PACKAGE_ID = "ATgmSamTV1"
		const val APP_ID = "ATgmSamTV1.ATgamingTV"
		private const val DEFAULT_TOOL_PATH = "/opt/usr/apps/tmp"
	}

	enum class Step { CONNECT, CERTIFICATE, SIGN, SEND, INSTALL, OPEN }

	class InstallException(val reason: Reason, message: String) : IOException(message)
	enum class Reason { NO_CONNECTION, NO_DUID, CERTIFICATE_REJECTED, CERTIFICATE_NOT_YET_VALID, OLD_TV, FAILED }

	/** Connects and reads the TV's DUID (the id the distributor certificate must name). */
	fun readDuid(): String
	{
		val sdb = connect()
		try
		{
			repeat(3) { attempt ->
				val out = try { sdb.shell("0 getduid") } catch(_: Exception) { "" }
				parseDuid(out)?.let { return it }
				if(attempt < 2) Thread.sleep(500)
			}
			throw InstallException(Reason.NO_DUID, "the TV did not report its DUID")
		}
		finally { sdb.close() }
	}

	fun install(
		appFiles: List<Pair<String, ByteArray>>,
		certs: SamsungCerts,
		step: (Step, Int?) -> Unit)
	{
		step(Step.CONNECT, null)
		val sdb = connect()
		try
		{
			val caps = try { sdb.capability() } catch(_: Exception) { emptyMap() }
			val toolPath = caps["sdk_toolpath"]?.takeIf { it.isNotBlank() } ?: DEFAULT_TOOL_PATH
			val version = caps["platform_version"]?.let { parseVersion(it) }

			// Tizen ≤ 4.0 also wants the device profile ("permit to install"); newer TVs read the signature only.
			step(Step.CERTIFICATE, null)
			if(version != null && version <= 400 && certs.deviceProfileFile.exists())
			{
				val target = if(version < 300) "/home/developer" else toolPath
				sdb.push(certs.deviceProfileFile.readBytes(), "$target/device-profile.xml")
			}
			if(certs.notBefore() > System.currentTimeMillis() + 60_000)
				throw InstallException(Reason.CERTIFICATE_NOT_YET_VALID, "certificate not valid yet")

			step(Step.SIGN, null)
			val wgt = WgtSigner.sign(appFiles, certs.authorIdentity(), certs.distributorIdentity())

			val remote = "$toolPath/ATgamingTV.wgt"
			step(Step.SEND, 0)
			sdb.push(wgt, remote) { step(Step.SEND, it) }

			step(Step.INSTALL, 0)
			var out = runInstall(sdb, remote, step)
			if(failed(out) && (out.contains("118, -11") || out.contains("118011") || out.contains("same id and different certificate")))
			{
				// installed before with another certificate: remove the old copy and try again
				try { sdb.shell("0 vd_appuninstall $PACKAGE_ID") } catch(_: Exception) {}
				sdb.push(wgt, remote)
				out = runInstall(sdb, remote, step)
			}
			if(failed(out))
			{
				val reason = when
				{
					out.contains("not valid yet") -> Reason.CERTIFICATE_NOT_YET_VALID
					out.contains("Check certificate error") || out.contains("118, -12") || out.contains("118012") -> Reason.CERTIFICATE_REJECTED
					out.contains("118, -4") || out.contains("118, -19") || out.contains("118019") -> Reason.OLD_TV
					else -> Reason.FAILED
				}
				throw InstallException(reason, out.lines().lastOrNull { it.contains("fail", true) } ?: out.takeLast(200))
			}

			step(Step.OPEN, null)
			try { sdb.shell("0 was_execute $APP_ID") } catch(_: Exception) {}
		}
		finally { sdb.close() }
	}

	private fun runInstall(sdb: SdbClient, remote: String, step: (Step, Int?) -> Unit): String
	{
		val out = StringBuilder()
		val percent = Regex("installing\\[(\\d+)]")
		sdb.shellLines("0 vd_appinstall $APP_ID $remote") { line ->
			out.append(line).append('\n')
			percent.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { step(Step.INSTALL, it.coerceIn(0, 100)) }
		}
		return out.toString()
	}

	private fun failed(out: String) =
		out.contains("install failed", true) || out.contains("download failed", true) || out.contains("failed[", true)

	private fun connect(): SdbClient
	{
		val sdb = SdbClient(ip, keyFile = sdbKey)
		try { sdb.connect() }
		catch(e: Exception) { throw InstallException(Reason.NO_CONNECTION, e.message ?: "no connection") }
		return sdb
	}

	private fun parseDuid(out: String): String? =
		out.lines().map { it.trim() }.firstOrNull { it.length in 8..64 && it.all { c -> c.isLetterOrDigit() } }

	/** "5.5" → 550, "4.0.0" → 400 */
	private fun parseVersion(v: String): Int?
	{
		val p = v.trim().split('.')
		val major = p.getOrNull(0)?.toIntOrNull() ?: return null
		val minor = p.getOrNull(1)?.toIntOrNull() ?: 0
		return major * 100 + minor * 10
	}
}
