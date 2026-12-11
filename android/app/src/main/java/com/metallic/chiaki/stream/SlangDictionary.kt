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
		"pissed off" to "angry",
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

	/**
	 * Curses and foreign words with a fixed Hebrew rendering, as Israelis actually say them.
	 * The on-device translator never sees them (it turns "fuck" into "מזדיין"): the sentence is cut
	 * around them, only the English pieces are translated, and the Hebrew is put back in place.
	 * Longer phrases win over shorter ones.
	 */
	private val FIXED_HEBREW = linkedMapOf(
		// fuck
		"shut the fuck up" to "סתום כבר את הפה",
		"get the fuck out" to "עוף מפה",
		"get the hell out" to "עוף מפה",
		"let's fucking go" to "יאללה, זזים",
		"lets fucking go" to "יאללה, זזים",
		"and away we go" to "ויאללה, זזים",
		"to hell with it" to "לעזאזל עם זה",
		"hell with it" to "לעזאזל עם זה",
		"what the fuck" to "מה לעזאזל",
		"who the fuck" to "מי לעזאזל",
		"where the fuck" to "איפה לעזאזל",
		"why the fuck" to "למה לעזאזל",
		"how the fuck" to "איך לעזאזל",
		"the fuck" to "לעזאזל",
		"for fuck's sake" to "נו באמת",
		"for fucks sake" to "נו באמת",
		"fuck you" to "לך תזדיין",
		"fuck off" to "עוף מפה",
		"fuck this" to "לעזאזל עם זה",
		"fuck that" to "לעזאזל עם זה",
		"fuck it" to "לעזאזל עם זה",
		"fuck me" to "שיט",
		"oh fuck" to "אוי שיט",
		"aw fuck" to "אוי שיט",
		"fucking hell" to "לעזאזל",
		"fucked up" to "דפוק",
		"we're fucked" to "אנחנו גמורים",
		"we are fucked" to "אנחנו גמורים",
		"i'm fucked" to "אני גמור",
		"i am fucked" to "אני גמור",
		"you're fucked" to "אתה גמור",
		"you are fucked" to "אתה גמור",
		"motherfucking" to "פאקינג",
		"motherfuckers" to "בני זונות",
		"motherfucker" to "בן זונה",
		"mothafucka" to "בן זונה",
		"fuckers" to "מניאקים",
		"fucker" to "מניאק",
		"fucking" to "פאקינג",
		"fuckin" to "פאקינג",
		"fucked" to "דפוק",
		"fuck" to "שיט",
		// shit
		"holy shit" to "וואו, שיט",
		"oh shit" to "אוי שיט",
		"aw shit" to "אוי שיט",
		"no shit" to "מה אתה אומר",
		"piece of shit" to "חתיכת חרא",
		"bullshit" to "שטויות",
		"shitty" to "מחורבן",
		"shithead" to "מטומטם",
		"shit" to "שיט",
		"crap" to "חרא",
		// damn / hell
		"goddammit" to "לעזאזל",
		"goddamnit" to "לעזאזל",
		"god damn it" to "לעזאזל",
		"goddamn" to "לעזאזל",
		"god damn" to "לעזאזל",
		"damn it" to "לעזאזל",
		"dammit" to "לעזאזל",
		"damn" to "לעזאזל",
		"what the hell" to "מה לעזאזל",
		"who the hell" to "מי לעזאזל",
		"where the hell" to "איפה לעזאזל",
		"the hell" to "לעזאזל",
		"go to hell" to "לך לעזאזל",
		"hell yeah" to "יאללה, כן!",
		"hell no" to "בחיים לא",
		"bloody hell" to "לעזאזל",
		// street talk the translator gets wrong
		"what's up" to "מה קורה",
		"whats up" to "מה קורה",
		"what's good" to "מה קורה",
		"losers" to "לוזרים",
		"loser" to "לוזר",
		"chill out" to "תירגע",
		"whoa" to "וואו",
		"shut up" to "שתוק",
		// insults
		"son of a bitch" to "בן זונה",
		"sons of bitches" to "בני זונות",
		"bitches" to "כלבות",
		"bitch" to "כלבה",
		"assholes" to "מניאקים",
		"asshole" to "מניאק",
		"dumbass" to "מטומטם",
		"jackass" to "אידיוט",
		"badass" to "קשוח",
		"dickhead" to "מניאק",
		"bastards" to "ממזרים",
		"bastard" to "ממזר",
		"pussy" to "פחדן",
		"screw you" to "לך תזדיין",
		// Spanish
		"señorita" to "סניוריטה",
		"senorita" to "סניוריטה",
		"hombre" to "אחי",
		"amigos" to "אמיגוס",
		"amigo" to "אמיגו",
		"cabrón" to "ממזר",
		"cabron" to "ממזר",
		"pendejo" to "מטומטם",
		"puta" to "זונה",
		"mierda" to "שיט",
		"coño" to "לעזאזל",
		"chica" to "בחורה",
		"por favor" to "בבקשה",
		"muchas gracias" to "תודה רבה",
		"adiós" to "ביי",
		"adios" to "ביי",
		"hola" to "הולה",
	)

	/**
	 * When a fixed phrase sits INSIDE a sentence ("You son of a bitch!", "Shut the fuck up and step up."), cutting there
	 * would translate the rest without its context. Then the phrase is softened in English instead, and the whole
	 * sentence goes to the translator in one piece. Phrases missing here (Spanish, "losers") are always cut.
	 * An empty value drops the word.
	 */
	private val SOFT_ENGLISH = mapOf(
		"shut the fuck up" to "shut up",
		"get the fuck out" to "get out",
		"get the hell out" to "get out",
		"let's fucking go" to "let's go",
		"lets fucking go" to "let's go",
		"what the fuck" to "what the hell",
		"who the fuck" to "who the hell",
		"where the fuck" to "where the hell",
		"why the fuck" to "why the hell",
		"how the fuck" to "how the hell",
		"the fuck" to "the hell",
		"for fuck's sake" to "for god's sake",
		"for fucks sake" to "for god's sake",
		"fuck you" to "screw you",
		"fuck off" to "get lost",
		"fuck this" to "forget this",
		"fuck that" to "forget that",
		"fuck it" to "forget it",
		"fucked up" to "messed up",
		"we're fucked" to "we're finished",
		"we are fucked" to "we are finished",
		"i'm fucked" to "I'm finished",
		"i am fucked" to "I am finished",
		"you're fucked" to "you're finished",
		"you are fucked" to "you are finished",
		"motherfucking" to "",
		"motherfuckers" to "bastards",
		"motherfucker" to "bastard",
		"mothafucka" to "bastard",
		"fuckers" to "jerks",
		"fucker" to "jerk",
		"fucking" to "",
		"fuckin" to "",
		"fucked" to "screwed",
		"fuck" to "",
		"piece of shit" to "piece of garbage",
		"bullshit" to "nonsense",
		"shitty" to "lousy",
		"shithead" to "idiot",
		"shit" to "crap",
		"goddammit" to "", "goddamnit" to "", "god damn it" to "", "goddamn" to "", "god damn" to "",
		"damn it" to "", "dammit" to "", "damn" to "",
		"bloody hell" to "",
		"son of a bitch" to "bastard",
		"sons of bitches" to "bastards",
		"assholes" to "jerks",
		"asshole" to "jerk",
		"dumbass" to "idiot",
		"jackass" to "idiot",
		"dickhead" to "jerk",
		"chill out" to "calm down",
		"whoa" to "wow",
	)

	private val FIXED_RE = Regex(
		FIXED_HEBREW.keys.sortedByDescending { it.length }.joinToString("|", "(?<![\\w'])(?:", ")(?![\\w'])") { Regex.escape(it) },
		RegexOption.IGNORE_CASE)

	/** One piece of a sentence: [english] to translate, or [hebrew] to use as it is. */
	data class Piece(val english: String?, val hebrew: String?)

	// "the fucking car" / "it's fucking cold": a curse used as an intensifier inside a sentence is dropped, so the
	// sentence stays whole for the translator ("the car", "it's cold"); cutting there would break the translation
	private val INTENSIFIER = Regex(
		"(?<![\\w'])(?:motherfucking|fucking|fuckin|goddamn|god damn|damn|bloody|freaking|frickin|friggin)\\s+" +
		"(?!(?:it|you|hell|right|good|well|straight|sure|man)(?![\\w']))(?=[a-z])",
		RegexOption.IGNORE_CASE)

	// "beat the fuck outta you" -> "beat you"; "say that shit again" -> "say that again"
	private val OUTTA = Regex("(?<![\\w'])(beat|kick|knock|scare|slap|whoop|smack)\\s+the\\s+(?:fuck|hell|shit|crap)\\s+(?:outta|out of)\\s+", RegexOption.IGNORE_CASE)
	private val THAT_SHIT = Regex("(?<![\\w'])(this|that)\\s+shit(?![\\w'])", RegexOption.IGNORE_CASE)

	private const val CLAUSE_EDGE = ",.!?:;…\"“”()-–—"

	/** Whether the phrase at [start, end) stands as its own clause: sentence edge or punctuation on both sides. */
	private fun standsAlone(text: String, start: Int, end: Int): Boolean
	{
		val before = text.substring(0, start).trimEnd()
		val after = text.substring(end).trimStart()
		return (before.isEmpty() || before.last() in CLAUSE_EDGE) && (after.isEmpty() || after.first() in CLAUSE_EDGE)
	}

	/**
	 * Cuts an (already normalized) sentence around the fixed Hebrew words that stand as their own clause
	 * ("Oh shit, the cops are here!"). Inside a clause they are softened in English instead, so the sentence
	 * stays whole. One English piece when nothing is cut.
	 */
	fun pieces(sentence: String): List<Piece>
	{
		var text = OUTTA.replace(sentence) { it.groupValues[1] + " " }
		text = THAT_SHIT.replace(text) { it.groupValues[1] }
		// only inside a sentence: a sentence that starts with "Fucking idiot!" keeps its curse
		text = INTENSIFIER.replace(text) { m -> if(m.range.first == 0) m.value else "" }
		val out = ArrayList<Piece>()
		val english = StringBuilder()
		var at = 0
		for(m in FIXED_RE.findAll(text))
		{
			english.append(text, at, m.range.first)
			at = m.range.last + 1
			val key = m.value.lowercase()
			val soft = SOFT_ENGLISH[key]
			if(soft != null && !standsAlone(text, m.range.first, m.range.last + 1))
			{
				english.append(if(english.isBlank() && soft.isNotEmpty()) matchCase(m.value, soft) else soft)
				continue
			}
			if(english.isNotEmpty()) out.add(Piece(tidy(english.toString(), out.isEmpty()), null))
			english.setLength(0)
			out.add(Piece(null, FIXED_HEBREW[key] ?: FIXED_HEBREW.entries.first { it.key.equals(m.value, true) }.value))
		}
		english.append(text.substring(at))
		if(english.isNotEmpty()) out.add(Piece(tidy(english.toString(), out.isEmpty()), null))
		return out
	}

	/** Spaces left by a dropped word; a sentence that now starts in lower case gets its capital back. */
	private fun tidy(s: String, sentenceStart: Boolean): String
	{
		var t = s.replace(Regex(" {2,}"), " ").replace(Regex(" +([,.!?:;…])"), "$1")
		if(sentenceStart)
		{
			t = t.trimStart()
			if(t.firstOrNull()?.isLowerCase() == true) t = t.replaceFirstChar { it.uppercaseChar() }
		}
		return t
	}

	/** Joins translated pieces: one space between them, none before punctuation. */
	fun joinPieces(parts: List<String>): String =
		parts.filter { it.isNotBlank() }.joinToString(" ")
			.replace(Regex("\\s+([,.!?:;…])"), "$1")
			.replace(Regex("^[,.:;]\\s*"), "")
			.replace(Regex("\\s{2,}"), " ")
			.trim()

	/** True when a piece has words worth sending to the translator (not just ", " or "!"). */
	fun hasWords(s: String) = s.any { it.isLetterOrDigit() }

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
	private val UNTITLED = Regex("ללא (?:שם|כותרת):\\s*")
	private val HEBREW_FIXES: List<Pair<Regex, String>> = listOf(
		Regex("^אח(?=[,!.?])") to "אחי",          // "Bro, ..." came out as "brother"
		Regex("(?<=[,،] )אח(?=[.!?]|$)") to "אחי",
		Regex("שוטר משטרה") to "שוטר",
	)

	/** Drops vowel marks (always); with [slang], fixes known stiff results ("אח," -> "אחי,"). */
	fun fixHebrew(text: String, slang: Boolean): String
	{
		var t = UNTITLED.replace(NIQQUD.replace(text, ""), "")
		if(slang)
			for((re, rep) in HEBREW_FIXES)
				t = re.replace(t, rep)
		return t
	}

	private fun matchCase(original: String, replacement: String): String =
		if(original.firstOrNull()?.isUpperCase() == true) replacement.replaceFirstChar { it.uppercaseChar() } else replacement
}
