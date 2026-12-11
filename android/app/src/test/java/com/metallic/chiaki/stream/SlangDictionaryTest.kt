package com.metallic.chiaki.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class SlangDictionaryTest
{
	/** Pieces with the English shown as [..], so a case reads as what the translator will see. */
	private fun cut(s: String) = SlangDictionary.pieces(SlangDictionary.normalize(s))
		.joinToString("") { it.hebrew ?: "[${it.english}]" }

	@Test fun curses() {
		assertEquals("שיט[!]", cut("Fuck!"))
		assertEquals("אוי שיט[, the police are here!]", cut("Oh shit, the cops are here!"))
		assertEquals("[What the hell are you doing?]", cut("What the fuck are you doing?"))
		assertEquals("[Get in the car!]", cut("Get in the fucking car!"))
		assertEquals("[It's cold out here.]", cut("It's fucking cold out here."))
		assertEquals("[Idiot!]", cut("Fucking idiot!"))
		assertEquals("לך תזדיין[, man.]", cut("Fuck you, man."))
		assertEquals("[You bastard!]", cut("You son of a bitch!"))
		assertEquals("[You bastard!]", cut("You motherfucker!"))
		assertEquals("בן זונה[!]", cut("Son of a bitch!"))
		assertEquals("לעזאזל[, I missed.]", cut("Damn, I missed."))
		assertEquals("לעזאזל[!]", cut("Goddammit!"))
		assertEquals("[That's nonsense.]", cut("That's bullshit."))
		assertEquals("שטויות[!]", cut("Bullshit!"))
	}

	@Test fun fromTheVideo() {
		assertEquals("מה קורה[, ]לוזרים[?]", cut("Sup, losers?"))
		assertEquals("[Want to say that again, ]כלבה[?]", cut("Wanna say that shit again, bitch?"))
		assertEquals("ויאללה, זזים[!]", cut("And away we go!"))
		assertEquals("מה קורה[, brother?]", cut("What's good, bro?"))
		assertEquals("[So let's go!]", cut("So let's fucking go!"))
		assertEquals("[Shut up and step up.]", cut("Shut the fuck up and step up."))
		assertEquals("סתום כבר את הפה[!]", cut("Shut the fuck up!"))
		assertEquals("וואו[. ]תירגע[.]", cut("Whoa. Chill out."))
		assertEquals("[No this is not even fair on you, brother, I'd beat you.]", cut("Nah this ain't even fair on you, bro, I'd beat the fuck outta you."))
		assertEquals("לעזאזל עם זה[.]", cut("Hell with it."))
		assertEquals("[Say something!]", cut("Fucking say something!"))
	}

	@Test fun untitled() {
		assertEquals("אז בואו נלך!", SlangDictionary.fixHebrew("ללא שם: אז בואו נלך!", true))
		assertEquals("אז בואו נלך!", SlangDictionary.fixHebrew("ללא שם: אז בואו נלך!", false))
	}

	@Test fun spanish() {
		assertEquals("[Hello, ]סניוריטה[.]", cut("Hello, señorita."))
		assertEquals("[Thank you, ]סניוריטה[!]", cut("Thank you, Senorita!"))
		assertEquals("ממזר[!]", cut("Cabrón!"))
	}

	@Test fun noFalseMatches() {
		assertEquals("[Shitake mushrooms and a classic hellhound.]", cut("Shitake mushrooms and a classic hellhound."))
		assertEquals("[I am going to get the scrap.]", cut("I'ma get the scrap."))
	}

	@Test fun join() {
		assertEquals("אוי שיט, המשטרה כאן!", SlangDictionary.joinPieces(listOf("אוי שיט", ", המשטרה כאן!")))
		assertEquals("שיט!", SlangDictionary.joinPieces(listOf("שיט", "!")))
		assertEquals("אתה בן זונה!", SlangDictionary.joinPieces(listOf("אתה", "בן זונה", "!")))
	}
}
