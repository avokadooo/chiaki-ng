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
		"snitching" to "informing",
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
		// Miami Spanglish (left untranslated otherwise)
		"pero like" to "but",
		"qué pasa" to "what's up",
		"que pasa" to "what's up",
		"dale" to "let's go",
		"vámonos" to "let's go",
		"vamonos" to "let's go",
		"ándale" to "hurry up",
		"andale" to "hurry up",
		"oye" to "hey",
		"mira" to "look",
		"chico" to "man",
		"acere" to "my friend",
		"asere" to "my friend",
		"amigo" to "friend",
		"mami" to "baby",
		"papi" to "baby",
		"coño" to "damn",
		"gracias" to "thanks",
		"dasit" to "that's it",
		// internet / Gen Z
		"no cap" to "honestly",
		"deadass" to "seriously",
		"lowkey" to "a little",
		"highkey" to "really",
		"fr" to "for real",
		"ngl" to "not going to lie",
		"tbh" to "to be honest",
		"sus" to "suspicious",
		"salty" to "bitter",
		"bussin" to "delicious",
		"rizz" to "charm",
		"slay" to "do great",
		"shook" to "shocked",
		"drip" to "style",
		"vibe" to "mood",
		"vibes" to "mood",
		"bestie" to "best friend",
		"shorty" to "girlfriend",
		"bae" to "my love",
		"boo" to "my love",
		"opps" to "enemies",
		"lmao" to "haha",
		"lol" to "haha",
		// crime / street
		"heist" to "robbery",
		"stash" to "hidden supply",
		"burner" to "disposable phone",
		"narc" to "police informer",
		"the joint" to "prison",
		"locked up" to "in prison",
		"lay low" to "hide for a while",
		"on the run" to "escaping",
		"trap house" to "drug house",
		"take the fall" to "take the blame",
		"Florida man" to "crazy Florida guy",
		"gator" to "alligator",
		// more contractions
		"lil" to "little",
		"prolly" to "probably",
		"I'ma" to "I am going to",
		"ima" to "I am going to",
		"'bout" to "about",
		"s'pose" to "suppose",
		"kiddo" to "kid",
		"nuthin" to "nothing",
		"somethin" to "something",
		"'til" to "until",
		"innit" to "is it not",
		"y'know" to "you know",
		"whaddaya" to "what do you",
		"whatcha gonna" to "what are you going to",
		"wassup" to "what's up",
		"sup" to "what's up",
		"imma" to "I am going to",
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

	// Hebrew clean-up after the on-device translation
	private val NIQQUD = Regex("[\u0591-\u05C7]")
	private val HEBREW_FIXES: List<Pair<Regex, String>> = listOf(
		Regex("^אח(?=[,!.?])") to "אחי",          // "Bro, ..." came out as "brother"
		Regex("(?<=[,،] )אח(?=[.!?]|$)") to "אחי",
		Regex("שוטר משטרה") to "שוטר",
	)

	/** Drops vowel marks (always); with [slang], fixes known stiff results ("אח," -> "אחי,"). */
	fun fixHebrew(text: String, slang: Boolean): String
	{
		var t = NIQQUD.replace(text, "")
		if(slang)
			for((re, rep) in HEBREW_FIXES)
				t = re.replace(t, rep)
		return t
	}

	private fun matchCase(original: String, replacement: String): String =
		if(original.firstOrNull()?.isUpperCase() == true) replacement.replaceFirstChar { it.uppercaseChar() } else replacement
}
