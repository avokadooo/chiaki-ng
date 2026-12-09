package com.atgaming.phone

import android.app.Application
import com.atgaming.phone.tv.SubtitleHub
import com.atgaming.phone.tv.SubtitleServer

class App : Application()
{
	lateinit var server: SubtitleServer
		private set

	override fun onCreate()
	{
		super.onCreate()
		SubtitleHub.init(this)
		SubtitleHub.setStatus(getString(R.string.tv_status_idle))
		server = SubtitleServer(Prefs(this))
		server.tvApk = { assets.open("androidtv/AT-gaming-TV.apk") }
		server.start()
	}
}
