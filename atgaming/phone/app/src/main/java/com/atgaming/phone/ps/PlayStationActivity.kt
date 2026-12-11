package com.atgaming.phone.ps

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.EditText
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.atgaming.phone.showRtl
import androidx.appcompat.app.AppCompatActivity
import com.atgaming.phone.HebrewLocale
import com.atgaming.phone.R
import com.atgaming.phone.ui.PageUi
import com.metallic.chiaki.lib.ChiakiLog
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.lib.DiscoveryService
import com.metallic.chiaki.lib.DiscoveryServiceOptions
import com.metallic.chiaki.lib.Regist
import com.metallic.chiaki.lib.RegistEventCanceled
import com.metallic.chiaki.lib.RegistEventFailed
import com.metallic.chiaki.lib.RegistEventSuccess
import com.metallic.chiaki.lib.RegistInfo
import com.metallic.chiaki.lib.Target
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

/**
 * PlayStation: sign in with Sony (account id only), find the consoles on the Wi-Fi, link one with the PIN
 * shown on the console, wake it up and start reading the picture.
 */
class PlayStationActivity : AppCompatActivity()
{
	private enum class Page { ACCOUNT, CONSOLES, LINK, LINKING }

	private lateinit var ui: PageUi
	private lateinit var store: PsStore
	private val main = Handler(Looper.getMainLooper())
	private var page = Page.CONSOLES
	private var discovery: DiscoveryService? = null
	private var hosts: List<DiscoveryHost> = emptyList()
	private var regist: Regist? = null
	/** console being linked: address, name, PS5 */
	private var linkHost: Triple<String, String, Boolean>? = null
	private var linkError: String? = null
	private var waking: String? = null

	private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
		val id = if(r.resultCode == Activity.RESULT_OK) r.data?.getStringExtra(PsnLoginActivity.EXTRA_ACCOUNT_ID) else null
		if(id != null) { store.accountId = id; go(Page.CONSOLES) }
	}

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_setup)
		ui = PageUi(this, findViewById(R.id.setupContent), findViewById(R.id.setupActions))
		store = PsStore(this)
		findViewById<View>(R.id.setupCounter).visibility = View.GONE
		findViewById<View>(R.id.setupBack).setOnClickListener { back() }
		onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = back() })
		page = if(store.accountId == null) Page.ACCOUNT else Page.CONSOLES
		render()
	}

	override fun onResume()
	{
		super.onResume()
		startDiscovery()
		if(page == Page.CONSOLES) render()
	}

	override fun onPause()
	{
		super.onPause()
		stopDiscovery()
	}

	override fun onDestroy()
	{
		regist?.let { it.stop(); it.dispose() }
		regist = null
		super.onDestroy()
	}

	private fun back()
	{
		when(page)
		{
			Page.LINK -> go(Page.CONSOLES)
			Page.LINKING -> { regist?.stop() }
			else -> finish()
		}
	}

	private fun go(p: Page) { page = p; render() }

	private fun render()
	{
		ui.clear()
		when(page)
		{
			Page.ACCOUNT -> renderAccount()
			Page.CONSOLES -> renderConsoles()
			Page.LINK -> renderLink()
			Page.LINKING -> { ui.title(getString(R.string.ps_link_title)); ui.spinner(getString(R.string.ps_linking)) }
		}
	}

	// ---------------------------------------------------------------- account

	private fun renderAccount()
	{
		ui.title(getString(R.string.ps_title))
		ui.desc(getString(R.string.ps_account_desc))
		ui.numbered(1, ui.html(getString(R.string.ps_step_remote_play)))
		ui.numbered(2, ui.html(getString(R.string.ps_step_rest)))
		ui.numbered(3, ui.html(getString(R.string.ps_step_login)))
		ui.note(getString(R.string.ps_privacy))
		ui.primary(getString(R.string.ps_login)) { login.launch(Intent(this, PsnLoginActivity::class.java)) }
	}

	// ---------------------------------------------------------------- consoles

	private fun renderConsoles()
	{
		ui.title(getString(R.string.ps_title))
		ui.desc(getString(R.string.ps_consoles_desc))
		val linked = store.consoles()
		val linkedMacs = linked.map { it.mac.lowercase() }.toSet()

		if(linked.isNotEmpty())
		{
			ui.section(getString(R.string.ps_section_linked))
			for(c in linked)
			{
				val h = hosts.firstOrNull { macOf(it) == c.mac.lowercase() }
				val (badge, color) = when
				{
					waking == c.mac -> getString(R.string.ps_state_waking) to R.color.at_amber
					h?.state == DiscoveryHost.State.READY -> getString(R.string.ps_state_ready) to R.color.at_green
					h?.state == DiscoveryHost.State.STANDBY -> getString(R.string.ps_state_standby) to R.color.at_amber
					else -> getString(R.string.ps_state_unknown) to R.color.at_text_secondary
				}
				ui.choice(R.drawable.ic_gamepad, c.name, (if(c.ps5) "PS5" else "PS4") + " · " + (h?.hostAddr ?: c.host), badge, color) { openConsole(c) }
					.setOnLongClickListener { forget(c); true }
			}
		}

		val others = hosts.filter { macOf(it) !in linkedMacs && it.hostAddr != null }
		// with a linked console there is nothing to wait for: show this section only when another console turns up
		if(linked.isEmpty() || others.isNotEmpty()) ui.section(getString(R.string.ps_section_found))
		if(linked.isEmpty() && others.isEmpty()) ui.spinner(getString(R.string.ps_searching))
		for(h in others)
		{
			ui.choice(R.drawable.ic_gamepad, h.hostName ?: "PlayStation", (if(h.isPS5) "PS5" else "PS4") + " · " + h.hostAddr,
				getString(R.string.ps_link_badge), R.color.at_cyan) { startLink(h.hostAddr!!, h.hostName ?: "PlayStation", h.isPS5) }
		}

		ui.secondary(getString(R.string.ps_add_ip)) { askIp() }
		ui.textButton(getString(R.string.ps_logout)) {
			store.accountId = null
			go(Page.ACCOUNT)
		}
	}

	private fun macOf(h: DiscoveryHost) = h.hostId?.lowercase() ?: ""

	private fun openConsole(c: PsStore.Console)
	{
		val h = hosts.firstOrNull { macOf(it) == c.mac.lowercase() }
		h?.hostAddr?.let { store.updateHost(c.mac, it) }
		if(h?.state == DiscoveryHost.State.STANDBY)
		{
			wake(c, h.hostAddr ?: c.host)
			return
		}
		startActivity(Intent(this, PsStreamActivity::class.java).putExtra(PsStreamActivity.EXTRA_MAC, c.mac))
	}

	/** Wakes the console from rest mode and opens the stream once discovery sees it ready. */
	private fun wake(c: PsStore.Console, address: String)
	{
		val key = c.registKey.let { k -> k.copyOfRange(0, k.indexOfFirst { it == 0.toByte() }.let { if(it < 0) k.size else it }) }
		val credential = try { String(key, StandardCharsets.UTF_8).toULong(16) } catch(_: NumberFormatException) { null }
		if(credential == null) { openStream(c); return }
		waking = c.mac
		render()
		try { DiscoveryService.wakeup(discovery, address, credential, c.ps5) } catch(_: Throwable) {}
		val started = System.currentTimeMillis()
		main.post(object : Runnable {
			override fun run()
			{
				if(isDestroyed || waking != c.mac) return
				val h = hosts.firstOrNull { macOf(it) == c.mac.lowercase() }
				if(h?.state == DiscoveryHost.State.READY || System.currentTimeMillis() - started > 30_000)
				{
					waking = null
					render()
					openStream(c)
				}
				else main.postDelayed(this, 1000)
			}
		})
	}

	private fun openStream(c: PsStore.Console) =
		startActivity(Intent(this, PsStreamActivity::class.java).putExtra(PsStreamActivity.EXTRA_MAC, c.mac))

	private fun forget(c: PsStore.Console)
	{
		MaterialAlertDialogBuilder(this)
			.setTitle(c.name)
			.setMessage(R.string.ps_forget_question)
			.setPositiveButton(R.string.ps_forget) { _, _ -> store.remove(c.mac); render() }
			.setNegativeButton(R.string.ps_cancel, null)
			.showRtl()
	}

	private fun askIp()
	{
		val edit = EditText(this).apply {
			inputType = InputType.TYPE_CLASS_TEXT
			hint = "192.168.1.20"
			textDirection = View.TEXT_DIRECTION_LTR
			gravity = Gravity.CENTER
		}
		MaterialAlertDialogBuilder(this)
			.setTitle(R.string.ps_add_ip)
			.setMessage(R.string.ps_add_ip_desc)
			.setView(edit)
			.setPositiveButton("PS5") { _, _ -> edit.text.toString().trim().takeIf { it.isNotEmpty() }?.let { startLink(it, "PS5", true) } }
			.setNeutralButton("PS4") { _, _ -> edit.text.toString().trim().takeIf { it.isNotEmpty() }?.let { startLink(it, "PS4", false) } }
			.showRtl()
	}

	// ---------------------------------------------------------------- link with the PIN

	private fun startLink(address: String, name: String, ps5: Boolean)
	{
		linkHost = Triple(address, name, ps5)
		linkError = null
		go(Page.LINK)
	}

	private fun renderLink()
	{
		val (address, name, ps5) = linkHost ?: return go(Page.CONSOLES)
		ui.title(getString(R.string.ps_link_title))
		ui.desc(getString(R.string.ps_link_desc, name))
		ui.numbered(1, ui.html(getString(if(ps5) R.string.ps_pin_steps_ps5 else R.string.ps_pin_steps_ps4)))
		ui.numbered(2, getString(R.string.ps_pin_type))
		val edit = EditText(this).apply {
			inputType = InputType.TYPE_CLASS_NUMBER
			filters = arrayOf(InputFilter.LengthFilter(8))
			textSize = 26f
			letterSpacing = 0.3f
			gravity = Gravity.CENTER
			textDirection = View.TEXT_DIRECTION_LTR
			hint = "00000000"
			setTextColor(getColor(R.color.at_text))
			setHintTextColor(getColor(R.color.at_text_secondary))
			setBackgroundResource(R.drawable.at_bg_input)
		}
		ui.content.addView(edit, ui.lp().apply { topMargin = ui.dp(16) })
		linkError?.let { ui.status(it, false) }
		ui.primary(getString(R.string.ps_link_button)) {
			val pin = edit.text.toString()
			if(pin.length != 8) { edit.error = getString(R.string.ps_pin_invalid); return@primary }
			link(address, name, ps5, pin.toInt())
		}
	}

	private fun link(address: String, name: String, ps5: Boolean, pin: Int)
	{
		val account = store.accountId?.let { Base64.decode(it, Base64.NO_WRAP) }
		if(account == null || account.size != RegistInfo.ACCOUNT_ID_SIZE) { go(Page.ACCOUNT); return }
		val info = RegistInfo(if(ps5) Target.PS5_1 else Target.PS4_10, address, false, null, account, pin)
		go(Page.LINKING)
		val log = ChiakiLog(ChiakiLog.Level.ERROR.value or ChiakiLog.Level.WARNING.value) { _, text -> android.util.Log.i("PsRegist", text) }
		try
		{
			regist = Regist(info, log) { e ->
				main.post {
					regist?.dispose()
					regist = null
					when(e)
					{
						is RegistEventSuccess ->
						{
							store.save(e.host, address)
							go(Page.CONSOLES)
						}
						RegistEventCanceled -> go(Page.LINK)
						RegistEventFailed -> { linkError = getString(R.string.ps_link_failed); go(Page.LINK) }
					}
				}
			}
		}
		catch(_: Exception)
		{
			linkError = getString(R.string.ps_link_failed)
			go(Page.LINK)
		}
	}

	// ---------------------------------------------------------------- discovery

	private fun startDiscovery()
	{
		if(discovery != null) return
		discovery = try
		{
			DiscoveryService(DiscoveryServiceOptions(16U, 3U, 500U, InetSocketAddress("255.255.255.255", 987))) { list ->
				main.post {
					val changed = list.map { macOf(it) to it.state } != hosts.map { macOf(it) to it.state }
					hosts = list
					if(changed && page == Page.CONSOLES) render()
				}
			}
		}
		catch(_: Throwable) { null }
	}

	private fun stopDiscovery()
	{
		discovery?.dispose()
		discovery = null
	}
}
