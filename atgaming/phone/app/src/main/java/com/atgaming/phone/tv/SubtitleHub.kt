package com.atgaming.phone.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Shared state between the translator, the server and the screens:
 * the current subtitle, the phone's status line, and which TVs may connect.
 */
object SubtitleHub
{
	private const val PREFS = "tv_pairing"
	private const val KEY_APPROVED = "approved"
	private const val KEY_DENIED = "denied"
	private const val CONNECTED_MS = 25_000L

	data class Tv(val id: String, val name: String)

	private val lock = Object()
	private val main = Handler(Looper.getMainLooper())
	private lateinit var appContext: Context

	@Volatile var seq = 0L; private set
	@Volatile var text: String? = null; private set
	/** Short status shown on the TV while there is no subtitle ("connect the Xbox on the phone"). */
	@Volatile var status = ""; private set

	@Volatile var pending: Tv? = null; private set
	private val lastSeen = HashMap<String, Long>()
	private val names = HashMap<String, String>()
	private val listeners = ArrayList<() -> Unit>()

	fun init(context: Context) { appContext = context.applicationContext }

	private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	fun isApproved(id: String) = prefs().getStringSet(KEY_APPROVED, emptySet())!!.contains(id)
	fun isDenied(id: String) = prefs().getStringSet(KEY_DENIED, emptySet())!!.contains(id)

	fun approve(tv: Tv, ok: Boolean)
	{
		val key = if(ok) KEY_APPROVED else KEY_DENIED
		val set = HashSet(prefs().getStringSet(key, emptySet())!!)
		set.add(tv.id)
		prefs().edit().putStringSet(key, set).apply()
		if(pending?.id == tv.id) pending = null
		changed()
	}

	/** Forget every paired TV (settings). */
	fun forgetAll()
	{
		prefs().edit().clear().apply()
		changed()
	}

	/** A TV asked to connect; returns "approved", "denied" or "pending". */
	fun hello(id: String, name: String): String
	{
		synchronized(lock) { names[id] = name }
		if(isApproved(id)) { seen(id); return "approved" }
		if(isDenied(id)) return "denied"
		if(pending?.id != id)
		{
			pending = Tv(id, name)
			changed()
		}
		return "pending"
	}

	fun seen(id: String)
	{
		val wasConnected = connectedTvs().isNotEmpty()
		synchronized(lock) { lastSeen[id] = SystemClock.elapsedRealtime() }
		if(!wasConnected) changed()
	}

	fun connectedTvs(): List<String>
	{
		val now = SystemClock.elapsedRealtime()
		synchronized(lock) {
			return lastSeen.filter { now - it.value < CONNECTED_MS }.keys.map { names[it] ?: "TV" }
		}
	}

	fun setSubtitle(value: String?)
	{
		synchronized(lock) {
			if(value == text) return
			text = value
			seq++
			lock.notifyAll()
		}
	}

	fun setStatus(value: String)
	{
		synchronized(lock) {
			if(value == status) return
			status = value
			seq++
			lock.notifyAll()
		}
		changed()
	}

	/** Blocks until something newer than [since] exists or [timeoutMs] passes. */
	fun waitFor(since: Long, timeoutMs: Long)
	{
		val end = SystemClock.elapsedRealtime() + timeoutMs
		synchronized(lock) {
			while(seq <= since)
			{
				val left = end - SystemClock.elapsedRealtime()
				if(left <= 0) return
				lock.wait(left)
			}
		}
	}

	fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
	fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }

	private fun changed()
	{
		main.post { synchronized(listeners) { ArrayList(listeners) }.forEach { it() } }
	}
}
