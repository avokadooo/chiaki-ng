package com.atgaming.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/**
 * "Subtitles over every screen": a small window above whatever the TV shows
 * (the console in the TV's own HDMI player, with game mode). Opening the app stops it.
 */
class OverlayService : Service(), PhoneLink.Listener
{
	private lateinit var link: PhoneLink
	private var wm: WindowManager? = null
	private var view: TextView? = null
	private var params: WindowManager.LayoutParams? = null

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onCreate()
	{
		super.onCreate()
		startInForeground()
		if(Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) { stopSelf(); return }
		wm = getSystemService(WINDOW_SERVICE) as WindowManager
		val v = TextView(this).apply {
			setTextColor(0xFFFFFFFF.toInt())
			typeface = android.graphics.Typeface.DEFAULT_BOLD
			gravity = Gravity.CENTER
			textDirection = View.TEXT_DIRECTION_RTL
			setLineSpacing(0f, 1.15f)
			val p = (14 * resources.displayMetrics.density).toInt()
			setPadding(p, p / 3, p, p / 3)
			visibility = View.GONE
		}
		val type = if(Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
			else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
		val lp = WindowManager.LayoutParams(
			WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
			WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
				WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
			PixelFormat.TRANSLUCENT)
		lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
		try { wm!!.addView(v, lp) } catch(_: Exception) { stopSelf(); return }
		view = v
		params = lp
		Toast.makeText(this, R.string.overlay_running, Toast.LENGTH_LONG).show()
		link = PhoneLink(this, this)
		link.start()
	}

	override fun onDestroy()
	{
		if(::link.isInitialized) link.stop()
		view?.let { try { wm?.removeView(it) } catch(_: Exception) {} }
		view = null
		super.onDestroy()
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

	override fun onPhone(kind: PhoneLink.Kind, title: String, hint: String) {}

	override fun onSubtitle(sub: PhoneLink.Subtitle)
	{
		val v = view ?: return
		val h = resources.displayMetrics.heightPixels
		SubtitleStyle.apply(v, sub, h) { bottom ->
			val lp = params ?: return@apply
			if(lp.y != bottom) { lp.y = bottom; try { wm?.updateViewLayout(v, lp) } catch(_: Exception) {} }
		}
	}

	private fun startInForeground()
	{
		val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
		val builder = if(Build.VERSION.SDK_INT >= 26)
		{
			nm.createNotificationChannel(NotificationChannel("overlay", getString(R.string.overlay_channel), NotificationManager.IMPORTANCE_LOW))
			Notification.Builder(this, "overlay")
		}
		else @Suppress("DEPRECATION") Notification.Builder(this)
		val n = builder.setSmallIcon(R.drawable.ic_stat).setContentTitle(getString(R.string.app_name))
			.setContentText(getString(R.string.overlay_running)).setOngoing(true).build()
		if(Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
		else startForeground(1, n)
	}
}
