// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.common.*
import com.metallic.chiaki.common.ext.putRevealExtra
import com.metallic.chiaki.common.ext.viewModelFactory
import com.metallic.chiaki.databinding.ActivityMainBinding
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.manualconsole.EditManualConsoleActivity
import com.metallic.chiaki.regist.RegistActivity
import com.metallic.chiaki.settings.SettingsActivity
import com.metallic.chiaki.stream.StreamActivity

class MainActivity : AppCompatActivity()
{
	override fun attachBaseContext(newBase: android.content.Context)
	{
		super.attachBaseContext(com.metallic.chiaki.common.HebrewLocale.wrap(newBase))
	}

	private lateinit var viewModel: MainViewModel

	private lateinit var binding: ActivityMainBinding

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		binding = ActivityMainBinding.inflate(layoutInflater)
		setContentView(binding.root)
		title = getString(R.string.app_name)

		binding.tileUsb.setOnClickListener { usbCaptureSubtitles() }
		binding.tileAdd.setOnClickListener { addConsoleDialog() }
		binding.tileSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
		binding.statusChip.setOnClickListener { stopSubtitles() }
		binding.discoveryChip.setOnClickListener {
			viewModel.discoveryManager.active = !(viewModel.discoveryActive.value ?: false)
		}

		viewModel = ViewModelProvider(this, viewModelFactory { MainViewModel(getDatabase(this), Preferences(this)) })
			.get(MainViewModel::class.java)

		val recyclerViewAdapter = DisplayHostRecyclerViewAdapter(this::hostTriggered, this::hostOptions)
		binding.hostsRecyclerView.adapter = recyclerViewAdapter
		binding.hostsRecyclerView.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
		binding.hostsRecyclerView.itemAnimator = null
		viewModel.displayHosts.observe(this, Observer {
			recyclerViewAdapter.hosts = it
			updateEmptyInfo()
		})

		viewModel.discoveryActive.observe(this, Observer { active ->
			binding.discoveryChip.setText(if(active) R.string.at_discovery_on else R.string.at_discovery_off)
			updateEmptyInfo()
		})

		binding.tileUsb.requestFocus()
	}

	private fun updateEmptyInfo()
	{
		val empty = viewModel.displayHosts.value?.isEmpty() ?: true
		binding.emptyInfoLayout.visibility = if(empty) View.VISIBLE else View.GONE
		binding.hostsRecyclerView.visibility = if(empty) View.INVISIBLE else View.VISIBLE
		if(empty)
		{
			val discoveryActive = viewModel.discoveryActive.value ?: false
			binding.emptyInfoImageView.setImageResource(if(discoveryActive) R.drawable.ic_discover_on else R.drawable.ic_discover_off)
			binding.emptyInfoTextView.setText(if(discoveryActive) R.string.at_empty_on else R.string.at_empty_off)
		}
	}

	/** Shows the green "subtitles running" chip and flips the USB tile to "stop". */
	private fun updateRunningState()
	{
		val running = com.metallic.chiaki.stream.HdmiSubtitleService.isRunning
		binding.statusChip.visibility = if(running) View.VISIBLE else View.GONE
		binding.tileUsbTitle.setText(if(running) R.string.at_tile_usb_stop else R.string.at_tile_usb)
		binding.tileUsbDesc.setText(if(running) R.string.at_tile_usb_stop_desc else R.string.at_tile_usb_desc)
	}

	private fun stopSubtitles()
	{
		com.metallic.chiaki.stream.HdmiSubtitleService.stop(this)
		android.widget.Toast.makeText(this, R.string.hdmi_subtitles_stopped, android.widget.Toast.LENGTH_LONG).show()
		binding.root.postDelayed({ updateRunningState() }, 300)
		updateRunningState()
		binding.tileUsb.requestFocus()
	}

	override fun onResume()
	{
		super.onResume()
		updateRunningState()
	}

	override fun onStart()
	{
		super.onStart()
		viewModel.discoveryManager.resume()
	}

	override fun onStop()
	{
		super.onStop()
		viewModel.discoveryManager.pause()
	}

	private fun addConsoleDialog()
	{
		val actions = listOf<Pair<String, () -> Unit>>(
			getString(R.string.at_add_register) to { showRegistration() },
			getString(R.string.at_add_manual) to { addManualConsole() })
		MaterialAlertDialogBuilder(this)
			.setTitle(R.string.at_add_title)
			.setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
	}

	private fun addManualConsole()
	{
		Intent(this, EditManualConsoleActivity::class.java).also {
			it.putRevealExtra(binding.tileAdd, binding.rootLayout)
			startActivity(it, ActivityOptions.makeSceneTransitionAnimation(this).toBundle())
		}
	}

	private fun showRegistration()
	{
		Intent(this, RegistActivity::class.java).also {
			it.putRevealExtra(binding.tileAdd, binding.rootLayout)
			startActivity(it, ActivityOptions.makeSceneTransitionAnimation(this).toBundle())
		}
	}

	/** Long press on a console card: edit / delete (manual consoles), wake up. */
	private fun hostOptions(host: DisplayHost)
	{
		val actions = mutableListOf<Pair<String, () -> Unit>>()
		if(host.registeredHost != null)
			actions += getString(R.string.host_action_wakeup) to { wakeupHost(host) }
		if(host is ManualDisplayHost)
		{
			actions += getString(R.string.at_host_edit) to { editHost(host) }
			actions += getString(R.string.at_host_delete) to { deleteHost(host) }
		}
		if(actions.isEmpty())
		{
			android.widget.Toast.makeText(this, R.string.at_host_no_actions, android.widget.Toast.LENGTH_SHORT).show()
			return
		}
		MaterialAlertDialogBuilder(this)
			.setTitle(host.name ?: host.host)
			.setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
	}

	/** OK on a console card: registered → one big remote-friendly action list, otherwise register it. */
	private fun hostTriggered(host: DisplayHost)
	{
		val registeredHost = host.registeredHost
		if(registeredHost == null)
		{
			MaterialAlertDialogBuilder(this)
				.setTitle(host.name ?: host.host)
				.setMessage(R.string.at_unregistered_hint)
				.setPositiveButton(R.string.at_register_now) { _, _ -> startRegistration(host) }
				.setNegativeButton(R.string.at_cancel) { _, _ -> }
				.showRtl()
			return
		}

		val hdmiRunning = com.metallic.chiaki.stream.HdmiSubtitleService.isRunning
		val actions = mutableListOf<Pair<String, () -> Unit>>(
			getString(if(hdmiRunning) R.string.host_action_hdmi_stop else R.string.host_action_hdmi) to { hdmiSubtitles(host) },
			getString(R.string.host_action_stream) to { streamInApp(host) },
			getString(R.string.host_action_subtitle_size) to { chooseSubtitleSize() },
			getString(R.string.host_action_subtitle_bottom) to { chooseSubtitleBottom() },
			getString(R.string.host_action_wakeup) to { wakeupHost(host) },
			getString(R.string.host_action_reregister) to { startRegistration(host) },
			getString(R.string.host_action_unregister) to { unregister(host) })
		if(host is ManualDisplayHost)
		{
			actions += getString(R.string.at_host_edit) to { editHost(host) }
			actions += getString(R.string.at_host_delete) to { deleteHost(host) }
		}
		MaterialAlertDialogBuilder(this)
			.setTitle(host.name ?: host.host)
			.setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
	}

	private fun streamInApp(host: DisplayHost)
	{
		val registeredHost = host.registeredHost ?: return
		fun connect() {
			// one stream at a time: the in-app stream replaces the HDMI subtitle stream
			com.metallic.chiaki.stream.HdmiSubtitleService.stop(this)
			val connectInfo = ConnectInfo(host.isPS5, host.host, registeredHost.rpRegistKey, registeredHost.rpKey, Preferences(this).videoProfile)
			Intent(this, StreamActivity::class.java).let {
				it.putExtra(StreamActivity.EXTRA_CONNECT_INFO, connectInfo)
				startActivity(it)
			}
		}

		if(host is DiscoveredDisplayHost && host.discoveredHost.state == DiscoveryHost.State.STANDBY)
		{
			MaterialAlertDialogBuilder(this)
				.setMessage(R.string.alert_message_standby_wakeup)
				.setPositiveButton(R.string.action_wakeup) { _, _ ->
					wakeupHost(host)
				}
				.setNeutralButton(R.string.action_connect_immediately) { _, _ ->
					connect()
				}
				.setNegativeButton(R.string.action_connect_cancel_connect) { _, _ -> }
				.showRtl()
		}
		else
			connect()
	}

	private fun startRegistration(host: DisplayHost)
	{
		Intent(this, RegistActivity::class.java).let {
			it.putExtra(RegistActivity.EXTRA_HOST, host.host)
			it.putExtra(RegistActivity.EXTRA_BROADCAST, false)
			if(host is ManualDisplayHost)
				it.putExtra(RegistActivity.EXTRA_ASSIGN_MANUAL_HOST_ID, host.manualHost.id)
			startActivity(it)
		}
	}

	private fun unregister(host: DisplayHost)
	{
		val registeredHost = host.registeredHost ?: return
		MaterialAlertDialogBuilder(this)
			.setMessage(getString(R.string.host_action_unregister_confirm, host.name ?: host.host))
			.setPositiveButton(R.string.action_delete) { _, _ ->
				com.metallic.chiaki.stream.HdmiSubtitleService.stop(this)
				viewModel.deleteRegisteredHost(registeredHost)
				android.widget.Toast.makeText(this, R.string.host_action_unregistered, android.widget.Toast.LENGTH_LONG).show()
			}
			.setNegativeButton(R.string.action_keep) { _, _ -> }
			.showRtl()
	}

	private fun chooseSubtitleSize()
	{
		val prefs = Preferences(this)
		val names = resources.getStringArray(R.array.subtitle_size_names)
		val values = resources.getStringArray(R.array.subtitle_size_values).map { it.toInt() }
		val current = values.indexOf(prefs.subtitleSizeSp).coerceAtLeast(0)
		MaterialAlertDialogBuilder(this)
			.setTitle(R.string.subtitle_size_title)
			.setSingleChoiceItems(names, current) { dialog, which ->
				prefs.subtitleSizeSp = values[which]
				dialog.dismiss()
			}
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
	}

	private fun chooseSubtitleBottom()
	{
		val prefs = Preferences(this)
		val names = resources.getStringArray(R.array.subtitle_bottom_names)
		val values = resources.getStringArray(R.array.subtitle_bottom_values).map { it.toInt() }
		val current = values.indexOf(prefs.subtitleBottomPercent).coerceAtLeast(0)
		MaterialAlertDialogBuilder(this)
			.setTitle(R.string.subtitle_bottom_title)
			.setSingleChoiceItems(names, current) { dialog, which ->
				prefs.subtitleBottomPercent = values[which]
				dialog.dismiss()
			}
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
	}

	/** Returns false (after explaining) when the floating window is not allowed yet. */
	private fun ensureOverlayPermission(): Boolean
	{
		if(com.metallic.chiaki.stream.HdmiSubtitleService.canDrawOverlays(this))
			return true
		MaterialAlertDialogBuilder(this)
			.setMessage(R.string.hdmi_subtitles_permission)
			.setPositiveButton(R.string.hdmi_subtitles_open_settings) { _, _ ->
				try
				{
					startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
						android.net.Uri.parse("package:$packageName")))
				}
				catch(e: Exception)
				{
					android.widget.Toast.makeText(this, R.string.hdmi_subtitles_permission, android.widget.Toast.LENGTH_LONG).show()
				}
			}
			.setNegativeButton(R.string.at_cancel) { _, _ -> }
			.showRtl()
		return false
	}

	private val usbPermissionAction get() = "$packageName.USB_CAPTURE_PERMISSION"

	/** Subtitles from a USB HDMI capture card (loop-out): no console, no Remote Play. */
	private fun usbCaptureSubtitles()
	{
		val service = com.metallic.chiaki.stream.HdmiSubtitleService
		if(service.isRunning)
		{
			stopSubtitles()
			return
		}
		if(!ensureOverlayPermission())
			return
		val device = com.metallic.chiaki.stream.UsbCaptureFrameSource.findCaptureDevice(this)
		if(device == null)
		{
			MaterialAlertDialogBuilder(this)
				.setMessage(R.string.usb_capture_not_found)
				.setPositiveButton(R.string.at_ok) { _, _ -> }
				.showRtl()
			return
		}
		val usb = getSystemService(android.hardware.usb.UsbManager::class.java)
		if(usb.hasPermission(device))
		{
			startUsbCapture(device)
			return
		}
		val receiver = object : android.content.BroadcastReceiver()
		{
			override fun onReceive(context: android.content.Context, intent: Intent)
			{
				try { unregisterReceiver(this) } catch(_: Exception) {}
				if(usb.hasPermission(device))
					startUsbCapture(device)
				else
					android.widget.Toast.makeText(this@MainActivity, R.string.usb_capture_denied, android.widget.Toast.LENGTH_LONG).show()
			}
		}
		val filter = android.content.IntentFilter(usbPermissionAction)
		androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
		val flags = if(android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0
		val pi = android.app.PendingIntent.getBroadcast(this, 0, Intent(usbPermissionAction).setPackage(packageName), flags)
		usb.requestPermission(device, pi)
	}

	private fun startUsbCapture(device: android.hardware.usb.UsbDevice)
	{
		com.metallic.chiaki.stream.HdmiSubtitleService.startUsb(this, device)
		binding.root.postDelayed({ updateRunningState() }, 300)
		android.widget.Toast.makeText(this, getString(R.string.usb_capture_starting) + "\n" + getString(R.string.usb_capture_hdcp_hint),
			android.widget.Toast.LENGTH_LONG).show()
	}

	private fun hdmiSubtitles(host: DisplayHost)
	{
		if(com.metallic.chiaki.stream.HdmiSubtitleService.isRunning)
		{
			stopSubtitles()
			return
		}
		val registeredHost = host.registeredHost ?: return
		if(!ensureOverlayPermission())
			return
		val connectInfo = ConnectInfo(host.isPS5, host.host, registeredHost.rpRegistKey, registeredHost.rpKey, Preferences(this).videoProfile)
		com.metallic.chiaki.stream.HdmiSubtitleService.start(this, connectInfo)
		android.widget.Toast.makeText(this, R.string.hdmi_subtitles_started, android.widget.Toast.LENGTH_LONG).show()
		binding.root.postDelayed({ updateRunningState() }, 300)
	}

	private fun wakeupHost(host: DisplayHost)
	{
		val registeredHost = host.registeredHost ?: return
		viewModel.discoveryManager.sendWakeup(host.host, registeredHost.rpRegistKey, registeredHost.target.isPS5)
	}

	private fun editHost(host: DisplayHost)
	{
		if(host !is ManualDisplayHost)
			return
		Intent(this, EditManualConsoleActivity::class.java).also {
			it.putExtra(EditManualConsoleActivity.EXTRA_MANUAL_HOST_ID, host.manualHost.id)
			startActivity(it)
		}
	}

	private fun deleteHost(host: DisplayHost)
	{
		if(host !is ManualDisplayHost)
			return
		MaterialAlertDialogBuilder(this)
			.setMessage(getString(R.string.alert_message_delete_manual_host, host.manualHost.host))
			.setPositiveButton(R.string.action_delete) { _, _ ->
				viewModel.deleteManualHost(host.manualHost)
			}
			.setNegativeButton(R.string.action_keep) { _, _ -> }
			.showRtl()
	}
}

/** Hebrew dialogs: right-to-left whatever the device language is. */
fun MaterialAlertDialogBuilder.showRtl(): androidx.appcompat.app.AlertDialog
{
	val dialog = create()
	dialog.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
	dialog.show()
	// a message dialog: put the remote's focus straight on the main button (one OK closes it)
	if(dialog.listView == null)
		(dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.takeIf { it.visibility == View.VISIBLE }
			?: dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE))?.requestFocus()
	return dialog
}
