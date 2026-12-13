// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import kotlin.math.max
import kotlin.math.min

/**
 * Text in the subtitle strip that is not dialogue: licence plates ("6EEK572", "6 EEK 572", "SAN ANDREAS"),
 * HUD numbers and signs. Pure logic, so it can be tested without a device.
 */
object SubtitleFilter
{
	private val SENTENCE_PUNCT = Regex("[.!?,:;…'\"]")
	// three lowercase letters in a row = a real word ("you", "car"); plates and HUD codes have none
	private val WORD = Regex("[a-z]{3}")

	// state / region names printed on plates and signs, ignored when they are the whole line
	private val PLATE_WORDS = setOf("sanandreas", "lossantos", "leonida", "vicecity", "libertycity", "northyankton", "blainecounty")

	fun isNoise(line: String): Boolean
	{
		val t = line.trim()
		if(t.isEmpty()) return true
		if(t.lowercase().filter { it.isLetter() } in PLATE_WORDS) return true
		val tokens = t.split(' ').filter { it.isNotEmpty() }
		val compact = tokens.joinToString("")
		val digits = compact.count { it.isDigit() }
		val letters = compact.count { it.isLetter() }
		val hasWord = WORD.containsMatchIn(t)

		// a token that mixes letters and digits ("8LOK542", "B0OK") in a short line
		if(tokens.size <= 4 && compact.length <= 12 && tokens.any { tk -> tk.any { it.isDigit() } && tk.any { it.isLetter() } })
			return true
		// short line with numbers and no real word ("6 EEK 572", "SA 12 345", "$500")
		if(tokens.size <= 4 && digits >= 2 && !hasWord)
			return true
		// a few capital letters / digits and no punctuation ("SAN ANDREAS", "LOS SANTOS", "EEK")
		if(tokens.size <= 3 && letters > 0 && !hasWord && t.none { it.isLowerCase() } && !SENTENCE_PUNCT.containsMatchIn(t))
			return true
		return false
	}

	/**
	 * Whether the subtitle strip changed enough to read it again. [a] and [b] are grey levels of the same grid.
	 * A new short line changes only a few cells, but those change a lot (white text on a dark scene), so a
	 * handful of strongly changed cells counts as much as a big change spread over the whole strip.
	 */
	fun changed(a: IntArray, b: IntArray): Boolean
	{
		if(a.size != b.size || a.isEmpty()) return true
		var sum = 0L
		var strong = 0
		for(i in a.indices)
		{
			val d = kotlin.math.abs(a[i] - b[i])
			sum += d
			if(d > 40) strong++
		}
		return sum.toDouble() / a.size >= 4.0 || strong >= 4
	}

	/**
	 * Game subtitles are centred; text off to the left or right of the strip (HUD, mini-map labels, signs) is not.
	 * [left] and [right] are the line's edges in pixels of a strip [stripWidth] wide.
	 */
	fun offCenter(left: Int, right: Int, stripWidth: Int): Boolean
	{
		if(stripWidth <= 0 || right <= left) return false
		val center = (left + right) / 2f
		return kotlin.math.abs(center - stripWidth / 2f) > stripWidth * 0.15f
	}

	/**
	 * Lines much smaller than the biggest text in the strip are not subtitles (a plate on a car next to a subtitle).
	 * [heights] are the line heights in pixels, in the same order as the lines.
	 */
	fun tooSmall(line: String, height: Int, maxHeight: Int): Boolean =
		maxHeight > 0 && height < maxHeight * 0.55f && line.trim().length <= 14

	/**
	 * Claude's reply is shown only when it is a Hebrew subtitle: not "SKIP", not a note about garbled OCR,
	 * not mostly English and not much longer than the English line.
	 */
	fun acceptTranslation(he: String, en: String): Boolean
	{
		val t = he.trim()
		if(t.isEmpty() || t.contains("SKIP") || t.contains("OCR", ignoreCase = true)) return false
		val hebrew = t.count { it in '\u05D0'..'\u05EA' }
		val latin = t.count { it in 'a'..'z' || it in 'A'..'Z' }
		if(hebrew == 0 || latin > hebrew) return false
		return t.length <= max(en.trim().length * 3, en.trim().length + 40)
	}

	fun normalize(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

	/** 1.0 = same text, by edit distance. */
	fun similarity(a: String, b: String): Double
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
}

/**
 * Remembers which sentences were shown. A sentence of 3+ words that comes back within [repeatMs] after it left the
 * screen is not shown again: a mission objective that stays on screen ("Deliver the safe to Felipe") would otherwise
 * blink, because our own subtitle covers it, it "disappears", and then it is read again.
 */
class ShownMemory(private val repeatMs: Long = 3 * 60 * 1000L, private val minSimilarity: Double = 0.75)
{
	private var onScreen: List<String> = emptyList()
	private val lastShown = LinkedHashMap<String, Long>()

	@Synchronized fun shown(sentences: List<String>, now: Long)
	{
		val keys = sentences.map { SubtitleFilter.normalize(it) }.filter { it.isNotEmpty() }
		onScreen = keys
		keys.forEach { lastShown.remove(it); lastShown[it] = now }
		lastShown.entries.removeAll { now - it.value > repeatMs }
	}

	@Synchronized fun cleared() { onScreen = emptyList() }

	@Synchronized fun isRepeat(sentence: String, now: Long): Boolean
	{
		if(sentence.trim().split(Regex("\\s+")).size < 3) return false // "Go!", "Yeah." are said again and again
		val key = SubtitleFilter.normalize(sentence)
		if(key.isEmpty()) return false
		if(onScreen.any { SubtitleFilter.similarity(key, it) >= minSimilarity }) return false // still the same subtitle
		return lastShown.any { (k, t) -> now - t <= repeatMs && SubtitleFilter.similarity(key, k) >= minSimilarity }
	}
}
