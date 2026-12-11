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
		assertEquals("מה לעזאזל[ are you doing?]", cut("What the fuck are you doing?"))
		assertEquals("[Get in the car!]", cut("Get in the fucking car!"))
		assertEquals("[It's cold out here.]", cut("It's fucking cold out here."))
		assertEquals("פאקינג[ idiot!]", cut("Fucking idiot!"))
		assertEquals("לך תזדיין[, man.]", cut("Fuck you, man."))
		assertEquals("[You ]בן זונה[!]", cut("You son of a bitch!"))
		assertEquals("[You ]בן זונה[!]", cut("You motherfucker!"))
		assertEquals("לעזאזל[, I missed.]", cut("Damn, I missed."))
		assertEquals("לעזאזל[!]", cut("Goddammit!"))
		assertEquals("[That's ]שטויות[.]", cut("That's bullshit."))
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
