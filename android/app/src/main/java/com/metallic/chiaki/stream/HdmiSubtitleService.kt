// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.IntentCompat
import androidx.lifecycle.Observer
import com.metallic.chiaki.R
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.lib.ChiakiAudio
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.session.*

/**
 * "Subtitles over HDMI": the PS5 is played directly on the TV's HDMI input while this service keeps a
 * hidden, muted Remote Play stream open. Subtitles are read from that stream and drawn in a floating
 * window on top of whatever is on screen.
 */
class HdmiSubtitleService : Service()
{
	companion object
	{
		const val EXTRA_CONNECT_INFO = "connect_info"
		const val EXTRA_USB_DEVICE = "usb_device"
		private const val ACTION_STOP = "com.metallic.chiaki.HDMI_SUBTITLES_STOP"
		private const val CHANNEL_ID = "hdmi_subtitles"
		private const val NOTIFICATION_ID = 7301

		@Volatile var isRunning = false
			private set
		/** True while running from a USB capture card (not Remote Play). */
		@Volatile var isUsbMode = false
			private set

		fun canDrawOverlays(context: Context) =
			Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

		fun start(context: Context, connectInfo: ConnectInfo)
		{
			val intent = Intent(context, HdmiSubtitleService::class.java).putExtra(EXTRA_CONNECT_INFO, connectInfo)
			if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
				context.startForegroundService(intent)
			else
				context.startService(intent)
		}

		/** Subtitles from a USB HDMI capture card (permission for [device] already granted). */
		fun startUsb(context: Context, device: android.hardware.usb.UsbDevice)
		{
			val intent = Intent(context, HdmiSubtitleService::class.java).putExtra(EXTRA_USB_DEVICE, device)
			if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
				context.startForegroundService(intent)
			else
				context.startService(intent)
		}

		fun stop(context: Context)
		{
			context.stopService(Intent(context, HdmiSubtitleService::class.java))
		}
	}

	private var session: StreamSession? = null
	private var translator: SubtitleTranslator? = null
	private var overlayRoot: View? = null
	private var stateObserver: Observer<StreamState>? = null
	private val frameSources = mutableListOf<FrameSource>()
	private var subtitleTextView: TextView? = null
	// The size can be changed while the overlay is up: apply it right away.
	private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		if(key == getString(R.string.preferences_subtitle_size_key))
			subtitleTextView?.post {
				subtitleTextView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, Preferences(this).subtitleSizeSp.toFloat())
			}
		if(key == getString(R.string.preferences_subtitle_bottom_key))
			subtitleTextView?.post { subtitleTextView?.let { applySubtitleBottom(it) } }
	}

	private fun subtitleBottomPx() = resources.displayMetrics.heightPixels * Preferences(this).subtitleBottomPercent / 100

	private fun applySubtitleBottom(view: View)
	{
		val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return
		lp.bottomMargin = subtitleBottomPx()
		view.layoutParams = lp
	}

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		if(intent?.action == ACTION_STOP)
		{
			stopSelf()
			return START_NOT_STICKY
		}
		startAsForeground()
		val usbDevice = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_USB_DEVICE, android.hardware.usb.UsbDevice::class.java) }
		if(usbDevice != null)
		{
			if(isRunning || !canDrawOverlays(this))
			{
				if(!isRunning) stopSelf()
				return START_NOT_STICKY
			}
			isRunning = true
			isUsbMode = true
			showUsbOverlay(usbDevice)
			return START_NOT_STICKY
		}
		val connectInfo = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CONNECT_INFO, ConnectInfo::class.java) }
		if(connectInfo == null || session != null || isRunning || !canDrawOverlays(this))
		{
			if(session == null)
				stopSelf()
			return START_NOT_STICKY
		}
		isRunning = true
		ChiakiAudio.setMuted(true)
		showOverlay(connectInfo)
		return START_NOT_STICKY
	}

	private fun startAsForeground()
	{
		val nm = getSystemService(NotificationManager::class.java)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
			nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.hdmi_subtitles_channel), NotificationManager.IMPORTANCE_LOW))
		val stopIntent = PendingIntent.getService(this, 0,
			Intent(this, HdmiSubtitleService::class.java).setAction(ACTION_STOP),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		@Suppress("DEPRECATION")
		val builder = if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
		val notification = builder
			.setContentTitle(getString(R.string.hdmi_subtitles_notification))
			.setSmallIcon(R.drawable.ic_console_ps5)
			.setOngoing(true)
			.addAction(Notification.Action.Builder(null, getString(R.string.hdmi_subtitles_stop), stopIntent).build())
			.build()
		if(Build.VERSION.SDK_INT >= 34)
			startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
		else
			startForeground(NOTIFICATION_ID, notification)
	}

	private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

	private class OverlayViews(val root: FrameLayout, val subtitleView: TextView, val debugView: TextView)

	/** Adds the floating window (subtitle line + optional diagnostics line) on top of everything. */
	private fun buildOverlay(): OverlayViews
	{
		val root = FrameLayout(this)

		val subtitleView = TextView(this).apply {
			setBackgroundColor(0xB3000000.toInt())
			setPadding(dp(16f), dp(6f), dp(16f), dp(6f))
			gravity = Gravity.CENTER
			textDirection = View.TEXT_DIRECTION_RTL
			setTextColor(0xFFFFFFFF.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, Preferences(this@HdmiSubtitleService).subtitleSizeSp.toFloat())
			setTypeface(typeface, android.graphics.Typeface.BOLD)
			setShadowLayer(4f, 0f, 0f, 0xFF000000.toInt())
			visibility = View.GONE
		}
		subtitleTextView = subtitleView
		androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).registerOnSharedPreferenceChangeListener(prefsListener)
		root.addView(subtitleView, FrameLayout.LayoutParams(
			FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
			Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
			marginStart = dp(120f)
			marginEnd = dp(120f)
			bottomMargin = subtitleBottomPx()
		})

		// Diagnostics line (top-left, small): frames, brightness, what OCR read.
		val debugView = TextView(this).apply {
			setBackgroundColor(0x99000000.toInt())
			setTextColor(0xFFFFFF00.toInt())
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
			setPadding(dp(6f), dp(3f), dp(6f), dp(3f))
			textDirection = View.TEXT_DIRECTION_LTR
		}
		root.addView(debugView, FrameLayout.LayoutParams(
			dp(420f), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
			topMargin = dp(8f)
			marginStart = dp(8f)
		})

		val showDebug = Preferences(this).subtitleDebug
		debugView.visibility = if(showDebug) View.VISIBLE else View.GONE

		@Suppress("DEPRECATION")
		val type = if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
			WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
		else
			WindowManager.LayoutParams.TYPE_PHONE
		val params = WindowManager.LayoutParams(
			WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
			WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
				WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
			PixelFormat.TRANSLUCENT)
		getSystemService(WindowManager::class.java).addView(root, params)
		overlayRoot = root
		return OverlayViews(root, subtitleView, debugView)
	}

	private fun newTranslator(source: FrameSource, views: OverlayViews): SubtitleTranslator
	{
		val prefs = Preferences(this)
		return SubtitleTranslator(source, views.subtitleView, if(prefs.subtitleDebug) views.debugView else null,
			ClaudeTranslator.fromPreferences(prefs), prefs.slangEnabled)
	}

	private fun showUsbOverlay(device: android.hardware.usb.UsbDevice)
	{
		val views = buildOverlay()
		val (source, info) = try { UsbCaptureFrameSource.open(this, device) }
			catch(e: Throwable) { null to e.toString() }
		if(source == null)
		{
			views.subtitleView.text = getString(R.string.usb_capture_open_failed, info)
			views.subtitleView.visibility = View.VISIBLE
			views.root.postDelayed({ stopSelf() }, 10000)
			return
		}
		frameSources.add(source)
		val tr = newTranslator(source, views)
		translator = tr
		tr.showText(getString(R.string.usb_capture_started, info))
		views.root.postDelayed({ tr.showText(null); tr.start() }, 3000)
	}

	private fun showOverlay(connectInfo: ConnectInfo)
	{
		val views = buildOverlay()
		val subtitleView = views.subtitleView
		val videoW = connectInfo.videoProfile.width
		val videoH = connectInfo.videoProfile.height

		// Fallback only: a tiny SurfaceView (practically invisible) that PixelCopy can read.
		val surfaceView = SurfaceView(this)
		surfaceView.holder.setFixedSize(videoW, videoH)
		views.root.addView(surfaceView, 0, FrameLayout.LayoutParams(2, 2, Gravity.TOP or Gravity.START))

		val streamSession = StreamSession(connectInfo, LogManager(this), false, StreamInput(this, Preferences(this)))
		session = streamSession

		// Preferred: the decoder renders straight into an ImageReader and we read the luma plane.
		val readerSource = ImageReaderFrameSource(videoW, videoH)
		frameSources.add(readerSource)
		streamSession.setOutputSurface(readerSource.surface)
		val tr = newTranslator(readerSource, views)
		translator = tr

		tr.showText(getString(R.string.hdmi_subtitles_connecting))
		val observer = Observer<StreamState> { state ->
			when(state)
			{
				is StreamStateConnected ->
				{
					tr.showText(getString(R.string.hdmi_subtitles_connected))
					subtitleView.postDelayed({ tr.showText(null); tr.start() }, 4000)
					// No frames from the ImageReader after a while: decode into the SurfaceView instead.
					subtitleView.postDelayed({
						if(session != null && readerSource.frameCount == 0L && surfaceView.holder.surface.isValid)
						{
							val viewSource = SurfaceViewFrameSource(surfaceView, videoW, videoH)
							frameSources.add(viewSource)
							streamSession.setOutputSurface(surfaceView.holder.surface)
							tr.source = viewSource
						}
					}, 8000)
				}
				is StreamStateLoginPinRequest -> fail(getString(R.string.hdmi_subtitles_pin))
				is StreamStateCreateError -> fail(getString(R.string.hdmi_subtitles_error, state.error.errorCode.toString()))
				is StreamStateQuit -> fail(getString(R.string.hdmi_subtitles_error, state.reasonString ?: state.reason.toString()))
				else -> {}
			}
		}
		stateObserver = observer
		streamSession.state.observeForever(observer)
		streamSession.resume()
	}

	private fun fail(message: String)
	{
		translator?.stop()
		translator?.showText(message)
		overlayRoot?.postDelayed({ stopSelf() }, 8000)
	}

	override fun onDestroy()
	{
		androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
		subtitleTextView = null
		isRunning = false
		isUsbMode = false
		stateObserver?.let { session?.state?.removeObserver(it) }
		translator?.release()
		translator = null
		session?.shutdown()
		session = null
		frameSources.forEach { it.release() }
		frameSources.clear()
		ChiakiAudio.setMuted(false)
		overlayRoot?.let { getSystemService(WindowManager::class.java).removeView(it) }
		overlayRoot = null
		super.onDestroy()
	}
}
