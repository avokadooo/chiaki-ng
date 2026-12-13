// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.util.Log
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.ThinkingConfigDisabled
import java.time.Duration
import java.util.concurrent.Executors

/**
 * Translates one subtitle sentence with Claude, using the lines just before it as context.
 * Runs on its own threads; [translate] never blocks the caller.
 * The API key is the user's own, typed into the app settings (never part of the APK).
 */
class ClaudeTranslator(apiKey: String)
{
	companion object
	{
		private const val TAG = "ClaudeTranslator"
		private const val MODEL = "claude-haiku-5-5"

		/** A translator when the settings ask for Claude and a key is set, else null (on-device only). */
		fun fromPreferences(preferences: com.metallic.chiaki.common.Preferences): ClaudeTranslator?
		{
			if(preferences.translationEngine != "claude") return null
			val key = preferences.claudeApiKey
			if(key.isBlank() || android.os.Build.VERSION.SDK_INT < 26) return null
			return try { ClaudeTranslator(key) } catch(e: Exception) { Log.w(TAG, "Claude client failed", e); null }
		}

		private const val SYSTEM_PROMPT =
			"You translate English video game subtitles (Grand Theft Auto, crime story, street talk) into Hebrew subtitles.\n" +
			"- Write natural spoken Israeli Hebrew, the way a good Hebrew subtitler would, not a literal translation.\n" +
			"- Understand slang, idioms and profanity and render their meaning and tone in Hebrew street language " +
			"(\"bro\" -> \"אחי\", \"we're screwed\" -> \"אנחנו גמורים\", \"no way\" -> \"אין מצב\").\n" +
			"- Curses as Israelis say them, not literally: \"fuck!\"/\"shit!\" -> \"שיט!\", \"what the fuck\" -> \"מה לעזאזל\", " +
			"\"fuck you\" -> \"לך תזדיין\", \"son of a bitch\" -> \"בן זונה\", \"asshole\" -> \"מניאק\".\n" +
			"- Spanish words keep their Spanish flavour (\"señorita\" -> \"סניוריטה\", \"amigo\" -> \"אמיגו\").\n" +
			"- Keep names of people, places, cars and brands in their usual form (Hebrew letters for people's names is fine).\n" +
			"- The text comes from OCR and may contain small errors: translate what was most likely meant.\n" +
			"- If the LINE is unreadable OCR garbage, or you cannot tell what it says, reply with exactly SKIP. " +
			"Never explain, never guess out loud, never ask for the line again: the reply is shown on screen as is.\n" +
			"- Translate only the line marked LINE. The earlier lines are context only.\n" +
			"- Keep it short like a subtitle. Reply with the Hebrew translation only: no quotes, no notes, no English."
	}

	/** Set once the key is rejected: no more requests this session. */
	@Volatile var disabledReason: String? = null
		private set

	// built on the first request (a translator thread), never on the main thread: it takes a moment
	private val clientLazy = lazy {
		AnthropicOkHttpClient.builder()
			.apiKey(apiKey)
			.timeout(Duration.ofSeconds(4))
			.maxRetries(0) // the caller gives up after 2.5 s anyway
			.build()
	}
	private val client: AnthropicClient get() = clientLazy.value

	private val executor = Executors.newFixedThreadPool(3) { r -> Thread(r, "claude-translate").apply { isDaemon = true } }

	init
	{
		// warm up the client in the background so the first subtitle is not slower
		executor.execute { try { client } catch(e: Exception) { Log.w(TAG, "Claude client failed", e) } }
	}

	/** [callback] runs on the translator thread with the Hebrew text, "" when there is nothing to show (garbled line), or null on any failure. */
	fun translate(sentence: String, context: List<String>, callback: (String?) -> Unit)
	{
		if(disabledReason != null) { callback(null); return }
		executor.execute { callback(translateBlocking(sentence, context)) }
	}

	private fun translateBlocking(sentence: String, context: List<String>): String?
	{
		if(disabledReason != null) return null
		val prompt = buildString {
			if(context.isNotEmpty())
			{
				append("Earlier lines (context):\n")
				context.forEach { append("- ").append(it).append('\n') }
				append('\n')
			}
			append("LINE: ").append(sentence)
		}
		return try
		{
			val params = MessageCreateParams.builder()
				.model(MODEL)
				.maxTokens(150L)
				.system(SYSTEM_PROMPT)
				// a one-line translation needs no long reasoning: keep it fast
				.thinking(ThinkingConfigDisabled.builder().build())
				.outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
				.addUserMessage(prompt)
				.build()
			val response = client.messages().create(params)
			if(response.stopReason().orElse(null) == StopReason.REFUSAL) return null
			val text = response.content().mapNotNull { block -> block.text().orElse(null)?.text() }
				.joinToString("").trim()
			if(text.isEmpty()) return null
			// "SKIP", or a note instead of a subtitle: nothing to show for this line (not a failure)
			if(SubtitleFilter.acceptTranslation(text, sentence)) text else { Log.i(TAG, "Not shown: $text"); "" }
		}
		catch(e: UnauthorizedException)
		{
			disabledReason = "מפתח Claude שגוי"
			Log.w(TAG, "API key rejected", e)
			null
		}
		catch(e: PermissionDeniedException)
		{
			disabledReason = "מפתח Claude ללא הרשאה"
			Log.w(TAG, "API key not permitted", e)
			null
		}
		catch(e: AnthropicServiceException)
		{
			// out of credit shows up as a 400 about the billing / credit balance
			if(e.statusCode() == 400 && (e.message ?: "").contains("credit", ignoreCase = true))
				disabledReason = "נגמר הקרדיט ב-Claude"
			Log.w(TAG, "Claude request failed (${e.statusCode()})", e)
			null
		}
		catch(e: Exception)
		{
			Log.w(TAG, "Claude request failed", e)
			null
		}
	}

	fun release()
	{
		executor.shutdownNow()
		if(clientLazy.isInitialized())
			try { client.close() } catch(_: Exception) {}
	}
}
