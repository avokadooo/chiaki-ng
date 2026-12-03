// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

/**
 * Rewrites street slang into plain English before the on-device translator sees it
 * ("gonna" -> "going to", "homie" -> "friend"), so the literal translation comes out readable.
 */
object SlangDictionary
{
	// whole words / phrases, case-insensitive; longer phrases first
	private val WORDS = linkedMapOf(
		"what's up" to "hello",
		"whatcha" to "what are you",
		"y'all" to "you all",
		"ya'll" to "you all",
		"ain't" to "is not",
		"gonna" to "going to",
		"gotta" to "have to",
		"wanna" to "want to",
		"finna" to "going to",
		"tryna" to "trying to",
		"kinda" to "kind of",
		"sorta" to "sort of",
		"lotta" to "lot of",
		"outta" to "out of",
		"lemme" to "let me",
		"gimme" to "give me",
		"dunno" to "do not know",
		"betcha" to "I bet you",
		"gotcha" to "I understand",
		"c'mon" to "come on",
		"cmon" to "come on",
		"'cause" to "because",
		"cuz" to "because",
		"coz" to "because",
		"cos" to "because",
		"ya" to "you",
		"yo" to "hey",
		"'em" to "them",
		"nah" to "no",
		"nope" to "no",
		"yep" to "yes",
		"yup" to "yes",
		"yeah" to "yes",
		"aight" to "alright",
		"bro" to "brother",
		"bruh" to "brother",
		"bro's" to "brother is",
		"dude" to "man",
		"homie" to "friend",
		"homies" to "friends",
		"homeboy" to "friend",
		"fam" to "family",
		"dawg" to "friend",
		"cuh" to "friend",
		"OG" to "veteran gangster",
		"cops" to "police",
		"cop" to "policeman",
		"five-o" to "police",
		"the feds" to "the federal agents",
		"po-po" to "police",
		"whip" to "car",
		"crib" to "house",
		"dough" to "money",
		"bucks" to "dollars",
		"strap" to "gun",
		"snitch" to "informer",
		"hood" to "neighborhood",
		"dope" to "great",
		"legit" to "real",
		"hella" to "very",
		"screwed" to "in big trouble",
		"busted" to "caught",
		"pissed" to "angry",
		"ain't nobody" to "nobody",
		"my bad" to "my mistake",
		"no way" to "impossible",
		"for real" to "seriously",
		"for sure" to "definitely",
		"you know what I'm saying" to "you understand me",
		"you feel me" to "you understand me",
		"I'm down" to "I agree",
		"let's roll" to "let's go",
	)

	private val PATTERNS: List<Pair<Regex, String>> = WORDS.entries
		.sortedByDescending { it.key.length }
		.map { (k, v) -> Regex("(?<![\\w'])" + Regex.escape(k) + "(?![\\w'])", RegexOption.IGNORE_CASE) to v }

	// "talkin'" -> "talking", "nothin'" -> "nothing"
	private val DROPPED_G = Regex("\\b(\\w{2,})in'(?!\\w)", RegexOption.IGNORE_CASE)

	fun normalize(text: String): String
	{
		var t = DROPPED_G.replace(text) { it.groupValues[1] + "ing" }
		for((re, rep) in PATTERNS)
			t = re.replace(t) { m -> matchCase(m.value, rep) }
		return t
	}

	private fun matchCase(original: String, replacement: String): String =
		if(original.firstOrNull()?.isUpperCase() == true) replacement.replaceFirstChar { it.uppercaseChar() } else replacement
}
