// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.regist

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.preference.PreferenceManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * PSN account id from Sony's own sign-in (the same client chiaki-ng's desktop app uses).
 * The user signs in on Sony's page; Sony answers with a one-time code in its redirect address;
 * the code is exchanged here for the numeric user id, which Remote Play needs as 8 little-endian bytes.
 */
object PsnAuth
{
	private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
	private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
	const val REDIRECT = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
	private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
	private const val SCOPE = "psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"

	val LOGIN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize?service_entity=urn:service-entity:psn" +
		"&response_type=code&client_id=$CLIENT_ID&redirect_uri=$REDIRECT&scope=${SCOPE.replace(" ", "%20")}" +
		"&request_locale=en_US&ui=pr&service_logo=ps&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&"

	private const val PREF_ACCOUNT_ID = "psn_account_id"

	/** Saved right away, so it survives leaving the app (e.g. to read the PIN on the console). */
	fun savedAccountId(context: Context): String? =
		PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_ACCOUNT_ID, null)?.takeIf { it.isNotBlank() }

	fun saveAccountId(context: Context, id: String?) =
		PreferenceManager.getDefaultSharedPreferences(context).edit().putString(PREF_ACCOUNT_ID, id?.trim()).apply()

	/** Accepts the whole redirect address, or just the code from it. Returns null when nothing usable is found. */
	fun extractCode(input: String): String?
	{
		val s = input.trim()
		if(s.isEmpty()) return null
		if(s.contains("code="))
		{
			val q = s.substringAfter("?", s)
			for(part in q.split('&', '#'))
			{
				if(part.startsWith("code=")) return Uri.decode(part.removePrefix("code=")).takeIf { it.isNotBlank() }
			}
			return null
		}
		if(s.startsWith("http", ignoreCase = true)) return null // an address without a code: Sony's page was not finished
		return s.takeIf { !it.contains(' ') && it.length >= 4 }
	}

	/** Blocking: call off the main thread. */
	fun fetchAccountId(code: String): String
	{
		val auth = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)
		val body = "grant_type=authorization_code&code=${URLEncoder.encode(code, "UTF-8")}&scope=${URLEncoder.encode(SCOPE, "UTF-8")}&redirect_uri=${URLEncoder.encode(REDIRECT, "UTF-8")}"
		val token = JSONObject(http(TOKEN_URL, auth, body)).getString("access_token")
		val info = JSONObject(http("$TOKEN_URL/$token", auth, null))
		return accountIdFromUserId(info.getString("user_id"))
	}

	fun accountIdFromUserId(userId: String): String
	{
		var v = userId.trim().toULong()
		val b = ByteArray(8)
		for(i in 0 until 8) { b[i] = (v and 0xffUL).toByte(); v = v shr 8 }
		return Base64.encodeToString(b, Base64.NO_WRAP)
	}

	private fun http(url: String, auth: String, postBody: String?): String
	{
		val c = URL(url).openConnection() as HttpURLConnection
		c.connectTimeout = 15000
		c.readTimeout = 15000
		c.setRequestProperty("Authorization", auth)
		if(postBody != null)
		{
			c.requestMethod = "POST"
			c.doOutput = true
			c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
			c.outputStream.use { it.write(postBody.toByteArray()) }
		}
		else c.setRequestProperty("Accept", "application/json")
		val code = c.responseCode
		val text = (if(code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
		if(code !in 200..299) throw IllegalStateException("HTTP $code")
		return text
	}
}
