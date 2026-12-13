// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.atgaming.phone.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Every [TICK_MS]: takes the subtitle strip of the latest frame from [source], runs OCR when it changed,
 * translates EN->HE on-device (slang rewritten first) and hands the result to [output] (null = hide).
 * With [claude], Claude translates instead; on-device only for a sentence Claude does not answer in time.
 * [debug], when given, receives a short diagnostics readout.
 * Copied from the AT-gaming TV app; only the output side differs (callbacks instead of views).
 */
class SubtitleTranslator(
	@Volatile var source: FrameSource,
	/** Called on the main thread with the Hebrew text, or null when the subtitle is gone. */
	private val output: (String?) -> Unit,
	private val debug: ((String) -> Unit)? = null,
	/** When set, sentences are translated by Claude only (on-device only when Claude fails). */
	private val claude: ClaudeTranslator? = null,
	/** Rewrite slang before the on-device translator and fix known Hebrew results after it. */
	private val slangEnabled: Boolean = true)
{
	companion object
	{
		private const val TAG = "SubtitleTranslator"
		var REGION = SubtitleRegion(0.17f, 0.72f, 0.83f, 0.96f) // the middle two thirds: subtitles are centred
		private const val TICK_MS = 200L // a phone is fast enough; every tick waited is subtitle delay
		private const val BUSY_TIMEOUT_MS = 9000L // up to 3 sentences may wait for Claude
		private const val FORCE_OCR_MS = 1000L // read again at least this often, even when the picture looks the same
		private const val EMPTY_TICKS_TO_HIDE = 5 // about 1 s, as before
		private const val SIMILARITY_SKIP = 0.85
		private const val STALE_LINE_MS = 12000L // a dialogue line is rarely on screen longer
		private const val LINE_FORGET_MS = 3000L
		private const val SHOWN_MAX_MS = 12000L
		private const val MAX_SENTENCES = 3
		private const val CLAUDE_TIMEOUT_MS = 2500L
		private const val CLAUDE_MAX_FAILURES = 3
	}

	private val mainHandler = Handler(Looper.getMainLooper())
	private val workThread = HandlerThread("subtitle-ocr").apply { start() }
	private val workHandler = Handler(workThread.looper)
	private val workExecutor = java.util.concurrent.Executor { workHandler.post(it) }

	// ML Kit clients take seconds to create on a slow TV: build them on the work thread, never on the main thread
	private val recognizerLazy = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
	private val translatorLazy = lazy {
		Translation.getClient(
			TranslatorOptions.Builder()
				.setSourceLanguage(TranslateLanguage.ENGLISH)
				.setTargetLanguage(TranslateLanguage.HEBREW)
				.build())
	}
	private val recognizer: TextRecognizer get() = recognizerLazy.value
	private val translator: Translator get() = translatorLazy.value

	init
	{
		workHandler.post { recognizer; translator }
	}
	private val cache = LruCache<String, String>(300)

	@Volatile private var running = false
	@Volatile private var busy = false
	@Volatile private var busySince = 0L
	@Volatile private var modelReady = false
	@Volatile private var downloading = false
	@Volatile private var released = false

	private var lastFingerprint: IntArray? = null
	private var lastOcrAt = 0L
	private var lastSource = ""
	private var emptyTicks = 0

	// diagnostics
	@Volatile private var missedFrames = 0L
	@Volatile private var ocrRuns = 0L
	@Volatile private var lastLuma = -1
	@Volatile private var lastOcr = ""
	@Volatile private var lastTranslation = ""
	@Volatile private var lastError = ""

	fun start()
	{
		if(running || released) return
		running = true
		if(!modelReady && !downloading)
		{
			downloading = true
			workHandler.post { downloadModel() }
		}
		workHandler.post(tick)
	}

	private fun downloadModel()
	{
		run {
			// only say "downloading" when the model is really missing (it is kept after the first time)
			com.google.mlkit.common.model.RemoteModelManager.getInstance()
				.isModelDownloaded(com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(TranslateLanguage.HEBREW).build())
				.addOnSuccessListener { present -> if(!present && !modelReady) showText("מוריד מודל תרגום… (פעם אחת בלבד)") }
			translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
				.addOnSuccessListener { modelReady = true; downloading = false; showText(null) }
				.addOnFailureListener {
					Log.e(TAG, "Model download failed", it)
					downloading = false
					lastError = "model: ${it.message}"
					showText("שגיאה בהורדת מודל התרגום")
				}
		}
	}

	fun stop()
	{
		running = false
		workHandler.removeCallbacks(tick)
	}

	fun release()
	{
		stop()
		released = true
		claude?.release()
		workHandler.post {
			if(recognizerLazy.isInitialized()) recognizer.close()
			if(translatorLazy.isInitialized()) translator.close()
		}
		workThread.quitSafely()
	}

	private val tick = object : Runnable
	{
		override fun run()
		{
			if(!running) return
			if(busy && SystemClock.elapsedRealtime() - busySince > BUSY_TIMEOUT_MS)
				busy = false // a frame request that never came back must not block forever
			if(modelReady && !busy) capture()
			// nothing new for a long time (static screen, e.g. a parked car's plate): clear the line
			if(modelReady && shownSince != 0L && SystemClock.elapsedRealtime() - shownSince > SHOWN_MAX_MS)
				showText(null)
			updateDebug()
			workHandler.postDelayed(this, TICK_MS)
		}
	}

	private fun capture()
	{
		busy = true
		busySince = SystemClock.elapsedRealtime()
		source.request(REGION, workHandler) { bmp ->
			if(bmp == null)
			{
				missedFrames++
				busy = false
			}
			else
				onFrame(bmp)
		}
	}

	private fun onFrame(bmp: Bitmap)
	{
		val fp = fingerprint(bmp)
		lastLuma = fp.average().toInt()
		// compared with the picture that was last READ, not the previous tick: a subtitle that fades in over a few
		// ticks changes little from tick to tick and used to be missed
		val prev = lastFingerprint
		val now = SystemClock.elapsedRealtime()
		if(prev != null && !SubtitleFilter.changed(prev, fp) && now - lastOcrAt < FORCE_OCR_MS)
		{
			busy = false
			return
		}
		lastFingerprint = fp
		lastOcrAt = now
		ocrRuns++
		recognizer.process(InputImage.fromBitmap(bmp, 0))
			.addOnSuccessListener(workExecutor) { result ->
				val now = SystemClock.elapsedRealtime()
				val lines = result.textBlocks.flatMap { it.lines }.sortedBy { it.boundingBox?.top ?: 0 }
				val maxHeight = lines.maxOfOrNull { it.boundingBox?.height() ?: 0 } ?: 0
				val text = lines
					.filter { !SubtitleFilter.tooSmall(it.text, it.boundingBox?.height() ?: maxHeight, maxHeight) }
					.filter { l -> l.boundingBox?.let { !SubtitleFilter.offCenter(it.left, it.right, bmp.width) } ?: true }
					.map { it.text.replace(Regex("\\s+"), " ").trim() }
					.filter { it.isNotEmpty() && !SubtitleFilter.isNoise(it) && !isStaleLine(it, now) }
				forgetUnseenLines(now)
				lastOcr = text.joinToString(" | ")
				onOcrLines(text)
			}
			.addOnFailureListener(workExecutor) {
				Log.w(TAG, "OCR failed", it)
				lastError = "ocr: ${it.message}"
				busy = false
			}
	}

	/**
	 * Lines are grouped into sentences: a line that does not end a sentence continues on the next one
	 * (one sentence wrapped over two lines). Each sentence is translated on its own and remembered, so when
	 * the game adds a new line under an old one, the old translation stays exactly the same and only the
	 * new one is added below it.
	 */
	private fun onOcrLines(lines: List<String>)
	{
		val text = lines.joinToString(" ")
		if(!looksLikeSubtitle(text))
		{
			emptyTicks++
			if(emptyTicks >= EMPTY_TICKS_TO_HIDE && lastSource.isNotEmpty())
			{
				lastSource = ""
				showText(null)
			}
			busy = false
			return
		}
		emptyTicks = 0
		if(sameText(normalize(text), normalize(lastSource)))
		{
			busy = false
			return
		}
		lastSource = text
		val sentences = groupSentences(lines).takeLast(MAX_SENTENCES)
		translateAll(sentences, 0, ArrayList(), text)
	}

	private fun groupSentences(lines: List<String>): List<String>
	{
		val out = ArrayList<String>()
		var cur = StringBuilder()
		for(line in lines)
		{
			if(cur.isNotEmpty()) cur.append(' ')
			cur.append(line)
			if(endsSentence(line))
			{
				out.add(cur.toString())
				cur = StringBuilder()
			}
		}
		if(cur.isNotEmpty()) out.add(cur.toString())
		return out
	}

	private fun endsSentence(line: String): Boolean
	{
		val t = line.trimEnd('"', '\'', '”', '’', ')', ' ')
		return t.endsWith('.') || t.endsWith('!') || t.endsWith('?') || t.endsWith('…') || t.endsWith(':')
	}

	/** Translation of a sentence seen before, tolerating small OCR differences. */
	private fun cachedTranslation(sentence: String): String?
	{
		cache.get(sentence)?.let { return it }
		val n = normalize(sentence)
		for(i in recentSentences.indices.reversed())
		{
			val (src, tr) = recentSentences[i]
			if(sameText(n, src)) return tr
		}
		return null
	}

	private val recentSentences = ArrayList<Pair<String, String>>()

	private fun remember(sentence: String, translation: String)
	{
		cache.put(sentence, translation)
		recentSentences.add(normalize(sentence) to translation)
		if(recentSentences.size > 30) recentSentences.removeAt(0)
	}

	// Claude mode: only Claude's text is shown. A sentence Claude does not answer in time is translated
	// on-device instead; after CLAUDE_MAX_FAILURES failures in a row the rest of the session is on-device.
	private val contextLines = ArrayList<String>()
	private var claudeFailures = 0
	@Volatile private var claudeOff = false
	@Volatile private var lastClaudeMs = -1L

	private val claudeActive get() = claude != null && !claudeOff && claude.disabledReason == null

	private fun claudeFailed()
	{
		claudeFailures++
		val reason = claude?.disabledReason
		if((reason != null || claudeFailures >= CLAUDE_MAX_FAILURES) && !claudeOff)
		{
			claudeOff = true
			lastError = "claude: ${reason ?: "no answer"}"
			showText("${reason ?: "Claude לא מגיב"} – עובר לתרגום מקומי")
		}
	}

	private fun translateOne(sentence: String, callback: (String?) -> Unit)
	{
		val c = claude
		if(c == null || !claudeActive)
		{
			translateLocal(sentence, callback)
			return
		}
		val context = contextLines.takeLast(3)
		contextLines.add(sentence)
		if(contextLines.size > 10) contextLines.removeAt(0)
		var settled = false
		val started = SystemClock.elapsedRealtime()
		val timeout = Runnable {
			if(!settled)
			{
				settled = true
				claudeFailed()
				translateLocal(sentence, callback)
			}
		}
		workHandler.postDelayed(timeout, CLAUDE_TIMEOUT_MS)
		c.translate(sentence, context) { he ->
			workHandler.post {
				if(settled) return@post // too late: the on-device translation is already used
				settled = true
				workHandler.removeCallbacks(timeout)
				if(he != null)
				{
					claudeFailures = 0
					lastClaudeMs = SystemClock.elapsedRealtime() - started
					callback(he)
				}
				else
				{
					claudeFailed()
					translateLocal(sentence, callback)
				}
			}
		}
	}

	private fun translateLocal(sentence: String, callback: (String?) -> Unit)
	{
		if(!slangEnabled)
		{
			translatePiece(sentence) { tr -> callback(tr?.let { SlangDictionary.fixHebrew(it, false) }) }
			return
		}
		// curses and Spanish words get their fixed Hebrew; only the English around them goes to the translator
		val pieces = SlangDictionary.pieces(SlangDictionary.normalize(sentence))
		val done = ArrayList<String>()
		fun next(i: Int)
		{
			if(i >= pieces.size) { callback(SlangDictionary.fixHebrew(SlangDictionary.joinPieces(done), true)); return }
			val p = pieces[i]
			when
			{
				p.hebrew != null -> { done.add(p.hebrew); next(i + 1) }
				!SlangDictionary.hasWords(p.english!!) -> { done.add(p.english.trim()); next(i + 1) }
				else -> translatePiece(p.english.trim()) { tr -> if(tr == null) callback(null) else { done.add(tr); next(i + 1) } }
			}
		}
		next(0)
	}

	private fun translatePiece(text: String, callback: (String?) -> Unit)
	{
		translator.translate(text)
			.addOnSuccessListener(workExecutor) { tr -> callback(tr) }
			.addOnFailureListener(workExecutor) {
				Log.w(TAG, "Translate failed", it)
				lastError = "translate: ${it.message}"
				callback(null)
			}
	}

	private fun translateAll(sentences: List<String>, index: Int, done: ArrayList<String>, source: String)
	{
		if(index >= sentences.size)
		{
			val tr = done.joinToString("\n")
			lastTranslation = tr.replace('\n', ' ')
			if(lastSource == source)
			{
				showText(tr)
				if(tr.isNotEmpty()) markShown(shownSentences)
			}
			busy = false
			return
		}
		if(index == 0) shownSentences.clear()
		val sentence = sentences[index]
		// a line that comes back after it was shown (a mission objective under our own subtitle): not again
		if(isRepeat(sentence))
		{
			translateAll(sentences, index + 1, done, source)
			return
		}
		val cached = cachedTranslation(sentence)
		if(cached != null)
		{
			if(cached.isNotEmpty()) { done.add(cached); shownSentences.add(sentence) }
			translateAll(sentences, index + 1, done, source)
			return
		}
		translateOne(sentence) { tr ->
			if(tr == null)
			{
				busy = false
				return@translateOne
			}
			remember(sentence, tr) // "" too: a garbled line is not sent to Claude again
			if(tr.isNotEmpty()) { done.add(tr); shownSentences.add(sentence) }
			translateAll(sentences, index + 1, done, source)
		}
	}
	@Volatile private var shownSince = 0L

	// sentences in the subtitle being built now, and the memory of what was already shown
	private val shownSentences = ArrayList<String>()
	private val shown = ShownMemory()

	private fun markShown(sentences: List<String>) = shown.shown(sentences, SystemClock.elapsedRealtime())
	private fun isRepeat(sentence: String) = shown.isRepeat(sentence, SystemClock.elapsedRealtime())

	fun showText(text: String?)
	{
		shownSince = if(text.isNullOrBlank()) 0L else SystemClock.elapsedRealtime()
		shown.cleared()
		mainHandler.post { output(if(text.isNullOrBlank()) null else text) }
	}

	private fun updateDebug()
	{
		val sink = debug ?: return
		val line = "${source.name} frames=${source.frameCount} miss=$missedFrames luma=$lastLuma " +
			"ocr#=$ocrRuns ${if(claude == null) "" else if(claudeActive) "claude=${lastClaudeMs}ms " else "claude=off "}model=${if(modelReady) "ok" else if(downloading) "dl" else "no"}\n" +
			"EN: ${lastOcr.take(60)}\nHE: ${lastTranslation.take(60)}" +
			(if(lastError.isNotEmpty()) "\nERR: ${lastError.take(80)}" else "")
		mainHandler.post { sink(line) }
	}

	// Lines that stay on screen for a long time are not dialogue (plates, signs, HUD): drop them.
	private val lineFirstSeen = HashMap<String, Long>()
	private val lineLastSeen = HashMap<String, Long>()

	private fun isStaleLine(line: String, now: Long): Boolean
	{
		val key = normalize(line)
		if(key.isEmpty()) return false
		val first = lineFirstSeen.getOrPut(key) { now }
		lineLastSeen[key] = now
		return now - first > STALE_LINE_MS
	}

	private fun forgetUnseenLines(now: Long)
	{
		val gone = lineLastSeen.filterValues { now - it > LINE_FORGET_MS }.keys
		gone.forEach { lineFirstSeen.remove(it); lineLastSeen.remove(it) }
	}

	private fun looksLikeSubtitle(t: String): Boolean
	{
		// Short lines count too ("Yes.", "No!", "Go!"): at least 2 letters, mostly letters.
		val letters = t.count { it.isLetter() }
		if(letters < 2) return false
		if(letters.toFloat() / t.length <= 0.5f) return false
		if(!t.contains(' ') && letters > 14) return false // one long "word" = OCR noise, not speech
		return true
	}

	/**
	 * The same text read again (OCR noise), not a line that grew: a subtitle typed out letter by letter
	 * ("I told you not" -> "I told you not to go.") must be translated again in full, not shown half.
	 */
	private fun sameText(now: String, before: String) = now.length <= before.length + 2 && similarity(now, before) >= SIMILARITY_SKIP

	private fun normalize(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

	private fun similarity(a: String, b: String) = SubtitleFilter.similarity(a, b)

	private fun fingerprint(bmp: Bitmap): IntArray
	{
		val fw = 128
		val fh = 24
		val out = IntArray(fw * fh)
		for(y in 0 until fh) for(x in 0 until fw)
		{
			val c = bmp.getPixel(x * bmp.width / fw, y * bmp.height / fh)
			out[y * fw + x] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
		}
		return out
	}

}
