// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.widget.TextView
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
 * Reads the subtitle strip of the decoded stream (PixelCopy of the whole frame, then a crop),
 * runs OCR + EN->HE translation on-device and shows the result in [subtitleView].
 * [frameWidth]/[frameHeight] = the stream resolution (the frame is scaled to at most 1920 wide).
 */
class SubtitleTranslator(
	private val surfaceView: SurfaceView,
	private val subtitleView: TextView,
	frameWidth: Int = 1280,
	frameHeight: Int = 720)
{
	companion object
	{
		private const val TAG = "SubtitleTranslator"
		var REGION_LEFT = 0.15f
		var REGION_RIGHT = 0.85f
		var REGION_TOP = 0.72f
		var REGION_BOTTOM = 0.96f
		private const val TICK_MS = 350L
		private const val MAX_FRAME_WIDTH = 1920
		private const val CHANGE_THRESHOLD = 6.0
		private const val EMPTY_TICKS_TO_HIDE = 3
		private const val SIMILARITY_SKIP = 0.85
	}

	private val mainHandler = Handler(Looper.getMainLooper())
	private val workThread = HandlerThread("subtitle-ocr").apply { start() }
	private val workHandler = Handler(workThread.looper)
	private val workExecutor = java.util.concurrent.Executor { workHandler.post(it) }

	private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
	private val translator: Translator = Translation.getClient(
		TranslatorOptions.Builder()
			.setSourceLanguage(TranslateLanguage.ENGLISH)
			.setTargetLanguage(TranslateLanguage.HEBREW)
			.build())
	private val cache = LruCache<String, String>(300)

	@Volatile private var running = false
	@Volatile private var busy = false
	@Volatile private var modelReady = false
	@Volatile private var downloading = false

	private val frameW: Int
	private val frameH: Int
	init
	{
		val fw = if(frameWidth > 0) frameWidth else 1280
		val fh = if(frameHeight > 0) frameHeight else 720
		val scale = min(1f, MAX_FRAME_WIDTH.toFloat() / fw)
		frameW = max(16, (fw * scale).toInt())
		frameH = max(9, (fh * scale).toInt())
	}
	private var frameBitmap: Bitmap? = null
	private var stripBitmap: Bitmap? = null
	private var lastFingerprint: IntArray? = null
	private var lastSource = ""
	private var emptyTicks = 0

	fun start()
	{
		if(running) return
		running = true
		if(!modelReady && !downloading)
		{
			downloading = true
			showText("מוריד מודל תרגום…")
			translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
				.addOnSuccessListener { modelReady = true; downloading = false; showText(null) }
				.addOnFailureListener { Log.e(TAG, "Model download failed", it); downloading = false; showText("שגיאה בהורדת מודל התרגום") }
		}
		workHandler.post(tick)
	}

	fun stop()
	{
		running = false
		workHandler.removeCallbacks(tick)
	}

	fun release()
	{
		stop()
		recognizer.close()
		translator.close()
		workThread.quitSafely()
	}

	private val tick = object : Runnable
	{
		override fun run()
		{
			if(!running) return
			if(modelReady && !busy) capture()
			workHandler.postDelayed(this, TICK_MS)
		}
	}

	private fun capture()
	{
		if(surfaceView.width <= 0 || surfaceView.height <= 0 || !surfaceView.holder.surface.isValid) return
		val frame = frameBitmap ?: Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888).also { frameBitmap = it }
		busy = true
		try
		{
			PixelCopy.request(surfaceView, frame, { result ->
				if(result == PixelCopy.SUCCESS) onFrame(crop(frame)) else busy = false
			}, workHandler)
		}
		catch(e: Exception)
		{
			Log.w(TAG, "PixelCopy failed", e)
			busy = false
		}
	}

	private fun crop(frame: Bitmap): Bitmap
	{
		val src = Rect((frame.width * REGION_LEFT).toInt(), (frame.height * REGION_TOP).toInt(),
			(frame.width * REGION_RIGHT).toInt(), (frame.height * REGION_BOTTOM).toInt())
		val w = max(1, src.width())
		val h = max(1, src.height())
		val old = stripBitmap
		val strip = if(old != null && old.width == w && old.height == h) old else {
			old?.recycle()
			Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { stripBitmap = it }
		}
		Canvas(strip).drawBitmap(frame, src, Rect(0, 0, w, h), null)
		return strip
	}

	private fun onFrame(bmp: Bitmap)
	{
		val fp = fingerprint(bmp)
		val prev = lastFingerprint
		lastFingerprint = fp
		if(prev != null && meanDiff(prev, fp) < CHANGE_THRESHOLD)
		{
			busy = false
			return
		}
		recognizer.process(InputImage.fromBitmap(bmp, 0))
			.addOnSuccessListener(workExecutor) { result ->
				val text = result.textBlocks.flatMap { it.lines }
					.sortedBy { it.boundingBox?.top ?: 0 }
					.joinToString(" ") { it.text }
					.replace(Regex("\\s+"), " ").trim()
				onOcrText(text)
			}
			.addOnFailureListener(workExecutor) { Log.w(TAG, "OCR failed", it); busy = false }
	}

	private fun onOcrText(text: String)
	{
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
		if(similarity(normalize(text), normalize(lastSource)) >= SIMILARITY_SKIP)
		{
			busy = false
			return
		}
		lastSource = text
		val cached = cache.get(text)
		if(cached != null)
		{
			showText(cached)
			busy = false
			return
		}
		translator.translate(text)
			.addOnSuccessListener(workExecutor) { tr ->
				cache.put(text, tr)
				if(lastSource == text) showText(tr)
				busy = false
			}
			.addOnFailureListener(workExecutor) { Log.w(TAG, "Translate failed", it); busy = false }
	}

	fun showText(text: String?)
	{
		mainHandler.post {
			if(text.isNullOrBlank())
				subtitleView.visibility = View.GONE
			else
			{
				subtitleView.text = text
				subtitleView.visibility = View.VISIBLE
			}
		}
	}

	private fun looksLikeSubtitle(t: String): Boolean
	{
		if(t.length < 4) return false
		val letters = t.count { it.isLetter() }
		return letters >= 4 && letters.toFloat() / t.length > 0.5f && t.contains(' ')
	}

	private fun normalize(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

	private fun similarity(a: String, b: String): Double
	{
		if(a.isEmpty() && b.isEmpty()) return 1.0
		if(a.isEmpty() || b.isEmpty()) return 0.0
		var prev = IntArray(b.length + 1) { it }
		var cur = IntArray(b.length + 1)
		for(i in 1..a.length)
		{
			cur[0] = i
			for(j in 1..b.length)
			{
				val cost = if(a[i - 1] == b[j - 1]) 0 else 1
				cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
			}
			val t = prev
			prev = cur
			cur = t
		}
		return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
	}

	private fun fingerprint(bmp: Bitmap): IntArray
	{
		val fw = 64
		val fh = 12
		val out = IntArray(fw * fh)
		for(y in 0 until fh) for(x in 0 until fw)
		{
			val c = bmp.getPixel(x * bmp.width / fw, y * bmp.height / fh)
			out[y * fw + x] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
		}
		return out
	}

	private fun meanDiff(a: IntArray, b: IntArray): Double
	{
		var sum = 0L
		for(i in a.indices) sum += abs(a[i] - b[i])
		return sum.toDouble() / a.size
	}
}
