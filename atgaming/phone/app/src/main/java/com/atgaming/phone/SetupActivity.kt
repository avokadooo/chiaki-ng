package com.atgaming.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.preference.PreferenceManager
import com.atgaming.phone.tv.SubtitleHub
import com.atgaming.phone.tv.SubtitleServer
import com.atgaming.phone.tvinstall.FoundTv
import com.atgaming.phone.tvinstall.SamsungAccount
import com.atgaming.phone.tvinstall.SamsungCertException
import com.atgaming.phone.tvinstall.SamsungCerts
import com.atgaming.phone.tvinstall.SamsungLoginActivity
import com.atgaming.phone.tvinstall.TvFinder
import com.atgaming.phone.tvinstall.TvInstaller
import java.io.File
import java.util.concurrent.Executors

/**
 * First-run wizard (console → TV → install on the TV → connect and test → done),
 * also opened from home with [EXTRA_TV_ONLY] for just the TV install.
 */
class SetupActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_TV_ONLY = "tv_only"
		private const val KEY_DONE = "setup_done"
		private const val KEY_TV_IP = "tv_ip"
		const val KEY_TV_KIND = "tv_kind"
		const val TV_SAMSUNG = "samsung"
		const val TV_ANDROID = "android"
		const val KEY_CONSOLE = "console"

		fun isPlayStation(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getString(KEY_CONSOLE, "xbox") == "ps"

		fun tvKind(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getString(KEY_TV_KIND, TV_SAMSUNG) ?: TV_SAMSUNG
		fun tvAppName(context: Context) = context.getString(if(tvKind(context) == TV_ANDROID) R.string.tv_app_android else R.string.tv_app_samsung)
		private const val SDB_PORT = 26101

		fun isDone(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY_DONE, false)
	}

	private enum class Page { CONSOLE, TV, INSTALL, CONNECT, DONE }
	private enum class Install { INTRO, FIND, DEVMODE, LOGIN, WORKING, SUCCESS, ERROR }
	private enum class Row { DUID, CERT_CREATE, CERTIFICATE, SIGN, SEND, INSTALL, OPEN }
	private enum class RowState { WAIT, ACTIVE, DONE, SKIP, FAIL }

	private lateinit var content: LinearLayout
	private lateinit var actions: LinearLayout
	private lateinit var pairing: PairingPrompt
	private val main = Handler(Looper.getMainLooper())
	private val pool = Executors.newCachedThreadPool { r -> Thread(r, "setup").apply { isDaemon = true } }
	private var tvOnly = false
	private var page = Page.CONSOLE
	private var install = Install.INTRO
	/** Bumped on every screen change, so late background results for an old screen are dropped. */
	private var gen = 0

	private var tvIp: String? = null
	private var account: SamsungAccount? = null
	private val rows = LinkedHashMap<Row, Pair<RowState, Int?>>()
	private var errorText: CharSequence = ""
	private var errorRejected = false
	private var devStatus: CharSequence? = null
	private var devStatusOk = false

	private val hubListener: () -> Unit = { if(page == Page.CONNECT) render() }
	private var shownTvs = false
	// the hub only reports changes; this also catches a TV that stopped asking
	private val connectTick: Runnable = object : Runnable {
		override fun run()
		{
			if(page == Page.CONNECT && SubtitleHub.connectedTvs().isNotEmpty() != shownTvs) render()
			main.postDelayed(this, 2000)
		}
	}

	private val login = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
		val acc = if(r.resultCode == Activity.RESULT_OK) SamsungLoginActivity.account(r.data) else null
		if(acc == null) Toast.makeText(this, R.string.setup_login_cancelled, Toast.LENGTH_SHORT).show()
		else { account = acc; startInstall() }
	}

	override fun attachBaseContext(newBase: Context) = super.attachBaseContext(HebrewLocale.wrap(newBase))

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		setContentView(R.layout.activity_setup)
		content = findViewById(R.id.setupContent)
		actions = findViewById(R.id.setupActions)
		pairing = PairingPrompt(this)
		tvOnly = intent.getBooleanExtra(EXTRA_TV_ONLY, false)
		tvIp = PreferenceManager.getDefaultSharedPreferences(this).getString(KEY_TV_IP, null)
		if(tvOnly) page = Page.TV
		findViewById<View>(R.id.setupBack).setOnClickListener { back() }
		render()
	}

	override fun onResume()
	{
		super.onResume()
		(application as App).server.start()
		pairing.resume()
		SubtitleHub.addListener(hubListener)
		if(page == Page.CONNECT) render()
		main.postDelayed(connectTick, 2000)
	}

	override fun onPause()
	{
		super.onPause()
		pairing.pause()
		SubtitleHub.removeListener(hubListener)
		main.removeCallbacks(connectTick)
	}

	override fun onDestroy()
	{
		gen++
		if(page == Page.CONNECT) SubtitleHub.setSubtitle(null)
		pool.shutdownNow()
		super.onDestroy()
	}

	@Deprecated("Deprecated in Java")
	override fun onBackPressed() { back() }

	// ---------------------------------------------------------------- navigation

	private fun back()
	{
		if(page == Page.INSTALL && install == Install.WORKING) return
		when
		{
			page == Page.INSTALL && install in setOf(Install.FIND) -> setInstall(Install.INTRO)
			page == Page.INSTALL && install in setOf(Install.DEVMODE, Install.ERROR, Install.LOGIN) -> setInstall(Install.FIND)
			page == Page.INSTALL && install == Install.SUCCESS && tvOnly -> finish()
			page == Page.TV && tvOnly -> finish()
			page == Page.CONSOLE -> finish()
			page == Page.DONE -> finishSetup()
			else -> go(Page.values()[page.ordinal - 1])
		}
	}

	private fun go(p: Page)
	{
		if(page == Page.CONNECT && p != Page.CONNECT) SubtitleHub.setSubtitle(null)
		page = p
		if(p == Page.INSTALL && install !in setOf(Install.SUCCESS)) install = Install.INTRO
		render()
		if(p == Page.CONNECT) sentTest = false
	}

	private fun setInstall(s: Install)
	{
		install = s
		render()
	}

	private fun finishSetup()
	{
		PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(KEY_DONE, true).apply()
		SubtitleHub.setSubtitle(null)
		startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
		finish()
	}

	// ---------------------------------------------------------------- rendering

	private fun render()
	{
		gen++
		content.removeAllViews()
		actions.removeAllViews()
		val back = findViewById<View>(R.id.setupBack)
		back.visibility = if(page == Page.INSTALL && install == Install.WORKING) View.INVISIBLE else View.VISIBLE
		renderProgress()
		when(page)
		{
			Page.CONSOLE -> renderConsole()
			Page.TV -> renderTv()
			Page.INSTALL -> renderInstall()
			Page.CONNECT -> renderConnect()
			Page.DONE -> renderDone()
		}
		findViewById<NestedScrollView>(R.id.setupScroll).scrollTo(0, 0)
	}

	private fun renderProgress()
	{
		val seg = findViewById<LinearLayout>(R.id.setupSegments)
		val counter = findViewById<TextView>(R.id.setupCounter)
		seg.removeAllViews()
		if(tvOnly) { seg.visibility = View.GONE; counter.text = ""; return }
		seg.visibility = View.VISIBLE
		val total = 4
		val current = page.ordinal + 1
		counter.text = if(page == Page.DONE) "" else getString(R.string.setup_step, current, total)
		for(i in 1..total)
		{
			val v = View(this)
			v.setBackgroundResource(if(i <= current) R.drawable.at_bg_segment_on else R.drawable.at_bg_segment)
			seg.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
				marginStart = if(i == 1) 0 else dp(6)
			})
		}
	}

	private fun renderConsole()
	{
		title(getString(R.string.setup_console_title))
		desc(getString(R.string.setup_console_desc))
		val ps = isPlayStation(this)
		fun pick(v: String) { PreferenceManager.getDefaultSharedPreferences(this).edit().putString(KEY_CONSOLE, v).apply(); render() }
		choice(R.drawable.ic_gamepad, getString(R.string.tile_xbox), getString(R.string.setup_console_xbox_desc), selected = !ps) { pick("xbox") }
		choice(R.drawable.ic_gamepad, getString(R.string.tile_ps), getString(R.string.setup_console_ps_desc), selected = ps) { pick("ps") }
		primary(getString(R.string.setup_next)) { go(Page.TV) }
	}

	private fun renderTv()
	{
		title(getString(R.string.setup_tv_title))
		desc(getString(R.string.setup_tv_desc))
		val kind = tvKind(this)
		fun pick(k: String) { PreferenceManager.getDefaultSharedPreferences(this).edit().putString(KEY_TV_KIND, k).apply(); render() }
		choice(R.drawable.ic_at_tv, getString(R.string.setup_tv_samsung), getString(R.string.setup_tv_samsung_desc),
			selected = kind == TV_SAMSUNG) { pick(TV_SAMSUNG) }
		choice(R.drawable.ic_at_tv, getString(R.string.setup_tv_android), getString(R.string.setup_tv_android_desc),
			selected = kind == TV_ANDROID) { pick(TV_ANDROID) }
		choice(R.drawable.ic_at_tv, getString(R.string.setup_tv_lg), getString(R.string.setup_tv_lg_desc), enabled = false, badge = getString(R.string.setup_soon))
		primary(getString(R.string.setup_next)) { go(Page.INSTALL) }
	}

	private fun renderAndroidTv()
	{
		title(getString(R.string.setup_atv_title))
		desc(getString(R.string.setup_atv_desc))
		val ip = SubtitleServer.localAddress()
		numbered(1, html(getString(R.string.setup_atv_s1)))
		numbered(2, html(getString(R.string.setup_atv_s2)))
		numbered(3, html(getString(R.string.setup_atv_s3)))
		if(ip == null) note(getString(R.string.setup_no_wifi))
		else
		{
			val address = "$ip:${SubtitleServer.PORT}/tv"
			val box = card(null as View?)
			box.addView(text(address, 24f, R.color.at_cyan, center = true, bold = true).apply {
				textDirection = View.TEXT_DIRECTION_LTR
				setTextIsSelectable(true)
			})
			box.addView(text(getString(R.string.setup_atv_copy), 14f, R.color.at_text_secondary, center = true).apply {
				setPadding(0, dp(8), 0, 0)
				setOnClickListener {
					val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
					cm.setPrimaryClip(android.content.ClipData.newPlainText("AT-gaming TV", "http://$address"))
					Toast.makeText(this@SetupActivity, R.string.setup_atv_copied, Toast.LENGTH_SHORT).show()
				}
			})
			small(getString(R.string.setup_atv_keep_open))
		}
		numbered(4, html(getString(R.string.setup_atv_s4)))
		numbered(5, html(getString(R.string.setup_atv_s5)))
		primary(getString(R.string.setup_atv_next)) { if(tvOnly) finish() else go(Page.CONNECT) }
	}

	private fun renderInstall()
	{
		if(tvKind(this) == TV_ANDROID) return renderAndroidTv()
		when(install)
		{
			Install.INTRO -> renderIntro()
			Install.FIND -> renderFind()
			Install.DEVMODE -> renderDevMode()
			Install.LOGIN -> renderLogin()
			Install.WORKING -> renderWorking()
			Install.SUCCESS -> renderSuccess()
			Install.ERROR -> renderError()
		}
	}

	private fun renderIntro()
	{
		title(getString(R.string.setup_install_title))
		desc(getString(R.string.setup_install_desc))
		listOf(R.string.setup_dev_title, R.string.setup_login_title, R.string.setup_intro_install).forEachIndexed { i, s ->
			numbered(i + 1, getString(s))
		}
		primary(getString(R.string.setup_next)) { setInstall(Install.FIND) }
		if(!tvOnly) textButton(getString(R.string.setup_install_skip)) { go(Page.CONNECT) }
	}

	private fun renderFind()
	{
		val phoneIp = SubtitleServer.localAddress()
		title(getString(R.string.setup_find_title))
		if(phoneIp == null)
		{
			note(getString(R.string.setup_no_wifi))
			primary(getString(R.string.setup_find_again)) { render() }
			return
		}
		desc(getString(R.string.setup_phone_ip, phoneIp), ltrNumbers = true)
		val status = desc(getString(R.string.setup_find_searching))
		val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
		content.addView(list)
		val spinner = spinner()

		// last TV first, then the whole network
		val g = gen
		val seen = HashSet<String>()
		fun add(tv: FoundTv) = ui(g) {
			if(!seen.add(tv.ip)) return@ui
			if(seen.size == 1) { status.text = getString(R.string.setup_find_found); status.visibility = View.VISIBLE }
			choice(R.drawable.ic_at_tv, tv.name.ifEmpty { "Samsung TV" },
				getString(R.string.setup_tv_item, tv.ip, tv.model), parent = list, selected = tv.ip == tvIp) { selectTv(tv) }
		}
		pool.execute {
			tvIp?.let { ip -> TvFinder.info(ip)?.let { add(it) } }
			TvFinder.scan(phoneIp) { add(it) }
			ui(g) {
				spinner.visibility = View.GONE
				if(seen.isEmpty()) { status.text = getString(R.string.setup_find_none); status.visibility = View.VISIBLE }
			}
		}

		section(getString(R.string.setup_find_manual))
		val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
		val input = EditText(this).apply {
			setBackgroundResource(R.drawable.at_bg_input)
			setTextColor(Color.WHITE)
			setHintTextColor(getColor(R.color.at_text_secondary))
			hint = getString(R.string.setup_find_manual_hint)
			inputType = InputType.TYPE_CLASS_PHONE
			keyListener = DigitsKeyListener.getInstance("0123456789.")
			imeOptions = EditorInfo.IME_ACTION_GO
			textDirection = View.TEXT_DIRECTION_LTR
			gravity = Gravity.CENTER
			setPadding(dp(14), 0, dp(14), 0)
			setText(tvIp ?: phoneIp.substringBeforeLast('.') + ".")
		}
		val go = TextView(this).apply {
			setText(R.string.setup_next)
			setBackgroundResource(R.drawable.at_bg_button_secondary)
			setTextColor(getColor(R.color.at_cyan))
			textSize = 15f
			gravity = Gravity.CENTER
			setPadding(dp(20), 0, dp(20), 0)
		}
		row.addView(input, LinearLayout.LayoutParams(0, dp(52), 1f))
		row.addView(go, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)).apply { marginStart = dp(10) })
		content.addView(row)
		val manualStatus = small(getString(R.string.setup_find_manual_help))
		val submit = {
			val ip = input.text.toString().trim()
			if(Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(ip))
			{
				val g2 = gen
				go.isEnabled = false
				pool.execute {
					val tv = TvFinder.info(ip) ?: if(TvFinder.portOpen(ip, SDB_PORT, 1500)) FoundTv(ip, "Samsung TV", "", null, null) else null
					ui(g2) {
						go.isEnabled = true
						if(tv != null) selectTv(tv) else { manualStatus.setText(R.string.setup_find_bad_ip); manualStatus.setTextColor(getColor(R.color.at_red)) }
					}
				}
			}
			else { manualStatus.setText(R.string.setup_find_bad_ip); manualStatus.setTextColor(getColor(R.color.at_red)) }
		}
		go.setOnClickListener { submit() }
		input.setOnEditorActionListener { _, _, _ -> submit(); true }

		secondary(getString(R.string.setup_find_again)) { render() }
	}

	private fun selectTv(tv: FoundTv)
	{
		tvIp = tv.ip
		PreferenceManager.getDefaultSharedPreferences(this).edit().putString(KEY_TV_IP, tv.ip).apply()
		devStatus = null
		setInstall(Install.DEVMODE)
		checkDevMode(tv)
	}

	private fun renderDevMode()
	{
		val phoneIp = SubtitleServer.localAddress() ?: "?"
		title(getString(R.string.setup_dev_title))
		desc(getString(R.string.setup_dev_desc))
		card(html(getString(R.string.setup_dev_steps, phoneIp)))
		small(getString(R.string.setup_dev_ip_changes))
		devStatus?.let { status(it, devStatusOk) }
		primary(getString(R.string.setup_dev_check)) { checkDevMode(null) }
		textButton(getString(R.string.setup_dev_anyway)) { startInstall() }
	}

	/** Reads developer mode from the TV; goes straight on when it is on, set to this phone and sdb answers. */
	private fun checkDevMode(known: FoundTv?)
	{
		val ip = tvIp ?: return
		val phoneIp = SubtitleServer.localAddress()
		val g = gen
		pool.execute {
			val tv = known ?: TvFinder.info(ip)
			val open = TvFinder.portOpen(ip, SDB_PORT, 2000)
			ui(g) {
				devStatusOk = false
				devStatus = when
				{
					tv == null && !open -> getString(R.string.setup_dev_not_found)
					tv?.developerMode == false -> getString(R.string.setup_dev_off)
					tv?.developerMode == true && phoneIp != null && !tv.developerIp.isNullOrEmpty() && tv.developerIp != phoneIp ->
						getString(R.string.setup_dev_wrong_ip, tv.developerIp, phoneIp)
					open -> { devStatusOk = true; getString(R.string.setup_dev_ok) }
					tv?.developerMode == true -> getString(R.string.setup_dev_restart)
					else -> getString(R.string.setup_dev_off)
				}
				if(devStatusOk) startInstall() else render()
			}
		}
	}

	private fun renderLogin()
	{
		title(getString(R.string.setup_login_title))
		desc(getString(R.string.setup_login_desc))
		primary(getString(R.string.setup_login_button)) { login.launch(Intent(this, SamsungLoginActivity::class.java)) }
	}

	// ---------------------------------------------------------------- the install itself

	private fun startInstall()
	{
		val ip = tvIp ?: return setInstall(Install.FIND)
		rows.clear()
		Row.values().forEach { rows[it] = RowState.WAIT to null }
		setInstall(Install.WORKING)
		val g = gen
		val certs = SamsungCerts(File(filesDir, "samsung"),
			resources.openRawResource(R.raw.samsung_author_ca).use { it.readBytes() },
			resources.openRawResource(R.raw.samsung_distributor_ca).use { it.readBytes() })
		val installer = TvInstaller(ip, File(filesDir, "sdb_key"))
		fun row(r: Row, s: RowState, p: Int? = null) = ui(g) {
			// everything before an active row is done
			if(s == RowState.ACTIVE) rows.keys.filter { it.ordinal < r.ordinal && rows[it]!!.first == RowState.ACTIVE }.forEach { rows[it] = RowState.DONE to null }
			rows[r] = s to p
			renderRowsOnly()
		}
		pool.execute {
			var current = Row.DUID
			try
			{
				row(Row.DUID, RowState.ACTIVE)
				val duid = installer.readDuid()
				row(Row.DUID, RowState.DONE)
				current = Row.CERT_CREATE
				if(!certs.covers(duid))
				{
					val acc = account
					if(acc == null) { ui(g) { setInstall(Install.LOGIN) }; return@execute }
					row(Row.CERT_CREATE, RowState.ACTIVE)
					certs.create(acc, duid) {}
					row(Row.CERT_CREATE, RowState.DONE)
				}
				else row(Row.CERT_CREATE, RowState.SKIP)
				val files = appFiles()
				installer.install(files, certs) { step, pct ->
					current = when(step)
					{
						TvInstaller.Step.CONNECT, TvInstaller.Step.CERTIFICATE -> Row.CERTIFICATE
						TvInstaller.Step.SIGN -> Row.SIGN
						TvInstaller.Step.SEND -> Row.SEND
						TvInstaller.Step.INSTALL -> Row.INSTALL
						TvInstaller.Step.OPEN -> Row.OPEN
					}
					row(current, RowState.ACTIVE, pct)
				}
				row(Row.OPEN, RowState.DONE)
				ui(g) { setInstall(Install.SUCCESS) }
			}
			catch(e: Exception)
			{
				val failedRow = current
				ui(g) {
					rows[failedRow] = RowState.FAIL to null
					errorRejected = false
					errorText = when(e)
					{
						is TvInstaller.InstallException -> when(e.reason)
						{
							TvInstaller.Reason.NO_CONNECTION -> getString(R.string.setup_err_connection, SubtitleServer.localAddress() ?: "?")
							TvInstaller.Reason.NO_DUID -> getString(R.string.setup_err_duid)
							TvInstaller.Reason.CERTIFICATE_REJECTED -> { errorRejected = true; getString(R.string.setup_err_rejected) }
							TvInstaller.Reason.CERTIFICATE_NOT_YET_VALID -> getString(R.string.setup_err_not_yet)
							TvInstaller.Reason.OLD_TV -> getString(R.string.setup_err_old_tv)
							TvInstaller.Reason.FAILED -> getString(R.string.setup_err_other, e.message ?: "")
						}
						is SamsungCertException -> { account = null; getString(R.string.setup_err_cert, e.code) }
						is java.net.UnknownHostException, is javax.net.ssl.SSLException -> getString(R.string.setup_err_network)
						is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException ->
							if(failedRow == Row.CERT_CREATE) getString(R.string.setup_err_network)
							else getString(R.string.setup_err_connection, SubtitleServer.localAddress() ?: "?")
						else -> getString(R.string.setup_err_other, e.message ?: e.javaClass.simpleName)
					}
					setInstall(Install.ERROR)
				}
			}
		}
	}

	private fun appFiles(): List<Pair<String, ByteArray>>
	{
		val out = ArrayList<Pair<String, ByteArray>>()
		fun walk(dir: String)
		{
			for(name in assets.list(dir).orEmpty())
			{
				val path = "$dir/$name"
				val children = assets.list(path).orEmpty()
				if(children.isEmpty()) out.add(path.removePrefix("tvapp/") to assets.open(path).use { it.readBytes() })
				else walk(path)
			}
		}
		walk("tvapp")
		return out
	}

	private var rowsBox: LinearLayout? = null

	private fun renderWorking()
	{
		title(getString(R.string.setup_progress_title))
		desc(getString(R.string.setup_progress_keep))
		val box = card(null as View?)
		rowsBox = box
		renderRowsOnly()
	}

	private fun renderRowsOnly()
	{
		val box = rowsBox ?: return
		if(page != Page.INSTALL || install !in setOf(Install.WORKING, Install.ERROR)) return
		box.removeAllViews()
		for((r, st) in rows)
		{
			val (state, pct) = st
			if(state == RowState.SKIP) continue
			val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
			val icon = FrameLayout(this)
			if(state == RowState.ACTIVE) icon.addView(ProgressBar(this).apply {
				isIndeterminate = true
				indeterminateTintList = ColorStateList.valueOf(getColor(R.color.at_cyan))
			}, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
			else icon.addView(TextView(this).apply {
				text = when(state) { RowState.DONE -> "✓"; RowState.FAIL -> "✕"; else -> "•" }
				setTextColor(getColor(when(state) { RowState.DONE -> R.color.at_green; RowState.FAIL -> R.color.at_red; else -> R.color.at_text_secondary }))
				textSize = 17f
				typeface = Typeface.DEFAULT_BOLD
				gravity = Gravity.CENTER
			}, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
			line.addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)))
			line.addView(TextView(this).apply {
				setText(rowLabel(r))
				textSize = 16f
				setTextColor(getColor(if(state == RowState.WAIT) R.color.at_text_secondary else R.color.at_text))
				if(state == RowState.ACTIVE) typeface = Typeface.DEFAULT_BOLD
			}, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
			if(state == RowState.ACTIVE && pct != null) line.addView(TextView(this).apply {
				text = "$pct%"
				textSize = 14f
				setTextColor(getColor(R.color.at_cyan))
				textDirection = View.TEXT_DIRECTION_LTR
			})
			box.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
		}
	}

	private fun rowLabel(r: Row) = when(r)
	{
		Row.DUID -> R.string.setup_s_duid
		Row.CERT_CREATE -> R.string.setup_s_cert_create
		Row.CERTIFICATE -> R.string.setup_s_cert
		Row.SIGN -> R.string.setup_s_sign
		Row.SEND -> R.string.setup_s_send
		Row.INSTALL -> R.string.setup_s_install
		Row.OPEN -> R.string.setup_s_open
	}

	private fun renderSuccess()
	{
		bigIcon("✓", android.R.color.white)
		title(getString(R.string.setup_installed_title), center = true)
		desc(getString(R.string.setup_installed_desc), center = true)
		if(tvOnly) primary(getString(R.string.setup_done_button)) { finish() }
		else primary(getString(R.string.setup_next)) { go(Page.CONNECT) }
	}

	private fun renderError()
	{
		title(getString(R.string.setup_error_title))
		note(errorText)
		rowsBox = card(null as View?)
		renderRowsOnly()
		primary(getString(R.string.setup_retry)) { startInstall() }
		if(errorRejected) secondary(getString(R.string.setup_new_cert)) {
			File(filesDir, "samsung").deleteRecursively()
			account = null
			startInstall()
		}
		textButton(getString(R.string.setup_find_again)) { setInstall(Install.FIND) }
	}

	// ---------------------------------------------------------------- connect and test

	private var sentTest = false

	private fun renderConnect()
	{
		title(getString(R.string.setup_connect_title))
		desc(html(getString(R.string.setup_connect_desc, tvAppName(this))))
		val tvs = SubtitleHub.connectedTvs()
		shownTvs = tvs.isNotEmpty()
		if(tvs.isEmpty())
		{
			val phoneIp = SubtitleServer.localAddress()
			card(null as View?).apply {
				addView(ProgressBar(this@SetupActivity).apply {
					isIndeterminate = true
					indeterminateTintList = ColorStateList.valueOf(getColor(R.color.at_cyan))
				}, LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL })
				addView(text(getString(R.string.setup_connect_wait), 16f, R.color.at_text, center = true), lp().apply { topMargin = dp(10) })
				addView(text(if(phoneIp == null) getString(R.string.setup_no_wifi) else getString(R.string.setup_phone_ip, phoneIp),
					13f, R.color.at_text_secondary, center = true), lp().apply { topMargin = dp(4) })
			}
			textButton(getString(R.string.setup_connect_later)) { go(Page.DONE) }
			return
		}
		if(!sentTest) { sentTest = true; sendTest() }
		status(getString(R.string.setup_connect_ok, tvs.joinToString(", ")), true)
		card(null as View?).apply {
			addView(text(getString(R.string.setup_connect_sent), 16f, R.color.at_text, center = true))
			addView(text(getString(R.string.setup_connect_test), 20f, R.color.at_cyan, center = true, bold = true), lp().apply { topMargin = dp(12) })
		}
		primary(getString(R.string.setup_connect_yes)) { go(Page.DONE) }
		secondary(getString(R.string.setup_connect_resend)) { sendTest() }
	}

	private fun sendTest()
	{
		SubtitleHub.setSubtitle(null)
		main.postDelayed({ if(page == Page.CONNECT) SubtitleHub.setSubtitle(getString(R.string.setup_connect_test)) }, 400)
	}

	private fun renderDone()
	{
		bigIcon("✓", android.R.color.white)
		title(getString(R.string.setup_done_title), center = true)
		card(text(getString(R.string.setup_done_desc, tvAppName(this)), 16f, R.color.at_text))
		primary(getString(R.string.setup_done_button)) { finishSetup() }
	}

	// ---------------------------------------------------------------- small view helpers

	private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
	private fun lp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

	private fun ui(g: Int, block: () -> Unit) = main.post { if(g == gen && !isDestroyed) block() }

	private fun html(s: String): CharSequence = Html.fromHtml(s.replace("\n", "<br>"), Html.FROM_HTML_MODE_LEGACY)

	private fun text(s: CharSequence, size: Float, color: Int, center: Boolean = false, bold: Boolean = false) = TextView(this).apply {
		text = s
		textSize = size
		setTextColor(getColor(color))
		setLineSpacing(0f, 1.2f)
		textDirection = View.TEXT_DIRECTION_RTL
		textAlignment = if(center) View.TEXT_ALIGNMENT_CENTER else View.TEXT_ALIGNMENT_VIEW_START
		if(center) gravity = Gravity.CENTER_HORIZONTAL
		if(bold) typeface = Typeface.DEFAULT_BOLD
	}

	private fun title(s: String, center: Boolean = false, add: Boolean = true): TextView
	{
		val v = text(s, 26f, R.color.at_text, center, bold = true)
		if(add) content.addView(v, lp())
		return v
	}

	private fun desc(s: CharSequence, center: Boolean = false, ltrNumbers: Boolean = false): TextView
	{
		val v = text(s, 15f, R.color.at_text_secondary, center)
		content.addView(v, lp().apply { topMargin = dp(8); bottomMargin = dp(12) })
		return v
	}

	private fun small(s: String): TextView
	{
		val v = text(s, 13f, R.color.at_text_secondary)
		content.addView(v, lp().apply { topMargin = dp(8) })
		return v
	}

	private fun section(s: String) =
		content.addView(text(s, 16f, R.color.at_text, bold = true), lp().apply { topMargin = dp(24); bottomMargin = dp(10) })

	private fun spinner() = ProgressBar(this).apply {
		isIndeterminate = true
		indeterminateTintList = ColorStateList.valueOf(getColor(R.color.at_cyan))
		content.addView(this, LinearLayout.LayoutParams(dp(32), dp(32)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
	}

	private fun card(body: CharSequence?): LinearLayout = card(body?.let { text(it, 15f, R.color.at_text) })

	private fun card(child: View?): LinearLayout
	{
		val box = LinearLayout(this).apply {
			orientation = LinearLayout.VERTICAL
			setBackgroundResource(R.drawable.at_bg_input)
			setPadding(dp(16), dp(16), dp(16), dp(16))
		}
		child?.let { box.addView(it, lp()) }
		content.addView(box, lp().apply { topMargin = dp(8) })
		return box
	}

	private fun note(s: CharSequence)
	{
		val v = text(s, 15f, R.color.at_text).apply {
			setBackgroundResource(R.drawable.at_bg_note)
			setPadding(dp(14), dp(12), dp(14), dp(12))
		}
		content.addView(v, lp().apply { topMargin = dp(12) })
	}

	private fun status(s: CharSequence, ok: Boolean)
	{
		val v = text(s, 15f, if(ok) R.color.at_green else R.color.at_amber, bold = true)
		content.addView(v, lp().apply { topMargin = dp(14) })
	}

	private fun numbered(n: Int, s: CharSequence)
	{
		val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
		row.addView(TextView(this).apply {
			text = n.toString()
			setTextColor(Color.WHITE)
			typeface = Typeface.DEFAULT_BOLD
			gravity = Gravity.CENTER
			setBackgroundResource(R.drawable.at_bg_logo)
		}, LinearLayout.LayoutParams(dp(30), dp(30)))
		row.addView(text(s, 16f, R.color.at_text), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
		content.addView(row, lp().apply { topMargin = dp(12) })
	}

	private fun bigIcon(s: String, color: Int)
	{
		content.addView(TextView(this).apply {
			text = s
			textSize = 40f
			setTextColor(getColor(color))
			gravity = Gravity.CENTER
			typeface = Typeface.DEFAULT_BOLD
			setBackgroundResource(R.drawable.at_bg_icon_circle)
		}, LinearLayout.LayoutParams(dp(88), dp(88)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(24); bottomMargin = dp(16) })
	}

	private fun choice(icon: Int, title: String, sub: String, selected: Boolean = false, enabled: Boolean = true,
		badge: String? = null, parent: LinearLayout = content, onClick: (() -> Unit)? = null): View
	{
		val card = LinearLayout(this).apply {
			orientation = LinearLayout.HORIZONTAL
			gravity = Gravity.CENTER_VERTICAL
			setBackgroundResource(R.drawable.at_bg_choice)
			setPadding(dp(16), dp(14), dp(16), dp(14))
			isSelected = selected
			isEnabled = enabled
			if(!enabled) alpha = 0.55f
			isClickable = enabled
			isFocusable = enabled
			onClick?.let { c -> setOnClickListener { c() } }
		}
		val frame = FrameLayout(this).apply { setBackgroundResource(R.drawable.at_bg_icon_circle) }
		frame.addView(ImageView(this).apply { setImageResource(icon) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
		card.addView(frame, LinearLayout.LayoutParams(dp(46), dp(46)))
		val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
		col.addView(text(title, 18f, R.color.at_text, bold = true))
		col.addView(text(sub, 13f, R.color.at_text_secondary))
		card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
		if(badge != null) card.addView(text(badge, 12f, R.color.at_amber).apply {
			setBackgroundResource(R.drawable.at_bg_segment)
			setPadding(dp(10), dp(4), dp(10), dp(4))
		})
		else if(selected) card.addView(text("✓", 20f, R.color.at_cyan, bold = true))
		parent.addView(card, lp().apply { topMargin = dp(12) })
		return card
	}

	private fun primary(s: String, onClick: () -> Unit) = button(s, R.drawable.at_bg_button, Color.WHITE, onClick)
	private fun secondary(s: String, onClick: () -> Unit) = button(s, R.drawable.at_bg_button_secondary, ContextCompat.getColor(this, R.color.at_text), onClick)

	private fun button(s: String, bg: Int, color: Int, onClick: () -> Unit)
	{
		val v = TextView(this).apply {
			text = s
			textSize = 17f
			typeface = Typeface.DEFAULT_BOLD
			setTextColor(color)
			gravity = Gravity.CENTER
			setBackgroundResource(bg)
			isClickable = true
			isFocusable = true
			if(bg == R.drawable.at_bg_button) setShadowLayer(4f, 0f, 1f, 0x66000000)
			setOnClickListener { onClick() }
		}
		actions.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)).apply { topMargin = dp(10) })
	}

	private fun textButton(s: String, onClick: () -> Unit)
	{
		val v = text(s, 15f, R.color.at_cyan, center = true).apply {
			gravity = Gravity.CENTER
			isClickable = true
			isFocusable = true
			setOnClickListener { onClick() }
		}
		actions.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(4) })
	}
}
