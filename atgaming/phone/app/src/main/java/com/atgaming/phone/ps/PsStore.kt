package com.atgaming.phone.ps

import android.content.Context
import android.util.Base64
import com.metallic.chiaki.lib.RegistHost
import com.metallic.chiaki.lib.Target
import org.json.JSONArray
import org.json.JSONObject

/** PlayStation data kept on this phone only: the PSN account id and the consoles linked with a PIN. */
class PsStore(context: Context)
{
	data class Console(
		val mac: String,          // hex, identifies the console
		val name: String,
		val ps5: Boolean,
		val target: Int,
		val host: String,         // last known address
		val registKey: ByteArray,
		val rpKey: ByteArray)

	private val sp = context.applicationContext.getSharedPreferences("playstation", Context.MODE_PRIVATE)

	/** 8-byte PSN account id, base64 (what the console's Remote Play needs). */
	var accountId: String?
		get() = sp.getString("account_id", null)
		set(v) { sp.edit().putString("account_id", v).apply() }

	fun consoles(): List<Console>
	{
		val arr = try { JSONArray(sp.getString("consoles", "[]")) } catch(_: Exception) { JSONArray() }
		return (0 until arr.length()).mapNotNull { i ->
			val o = arr.optJSONObject(i) ?: return@mapNotNull null
			try
			{
				Console(o.getString("mac"), o.optString("name"), o.optBoolean("ps5"), o.optInt("target"), o.optString("host"),
					b64(o.getString("regist_key")), b64(o.getString("rp_key")))
			}
			catch(_: Exception) { null }
		}
	}

	fun find(mac: String?) = mac?.let { m -> consoles().firstOrNull { it.mac.equals(m, true) } }

	fun save(host: RegistHost, address: String)
	{
		val mac = host.serverMac.joinToString("") { "%02x".format(it) }
		put(Console(mac, host.serverNickname, host.target.isPS5, host.target.value, address, host.rpRegistKey, host.rpKey))
	}

	fun updateHost(mac: String, address: String)
	{
		val c = find(mac) ?: return
		if(c.host != address) put(c.copy(host = address))
	}

	fun remove(mac: String) = write(consoles().filterNot { it.mac.equals(mac, true) })

	private fun put(c: Console) = write(consoles().filterNot { it.mac.equals(c.mac, true) } + c)

	private fun write(list: List<Console>)
	{
		val arr = JSONArray()
		list.forEach {
			arr.put(JSONObject().put("mac", it.mac).put("name", it.name).put("ps5", it.ps5).put("target", it.target)
				.put("host", it.host).put("regist_key", enc(it.registKey)).put("rp_key", enc(it.rpKey)))
		}
		sp.edit().putString("consoles", arr.toString()).apply()
	}

	fun target(c: Console) = Target.fromValue(c.target)

	private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
	private fun b64(s: String) = Base64.decode(s, Base64.NO_WRAP)
}
