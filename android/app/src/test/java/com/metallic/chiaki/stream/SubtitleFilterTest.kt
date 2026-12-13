package com.metallic.chiaki.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFilterTest
{
	@Test fun plates() {
		for(s in listOf("6EEK572", "6 EEK 572", "8LOK542", "SAN ANDREAS", "San Andreas", "LOS SANTOS", "B0OK 572", "46 EEK", "GTA 6X", "SA 12 345", "\$500", "EEK", "12ABC345"))
			assertTrue(s, SubtitleFilter.isNoise(s))
	}

	@Test fun dialogue() {
		for(s in listOf("Yes.", "No!", "Go!", "Call 911!", "I need 500 dollars.", "Welcome to Los Santos.", "Get in the car!",
				"FRANKLIN:", "What?", "Hey, Lamar", "OK.", "I owe you 20 bucks.", "Let's go", "Trevor, wait"))
			assertFalse(s, SubtitleFilter.isNoise(s))
	}

	@Test fun centred() {
		// strip 1000 px wide
		assertFalse(SubtitleFilter.offCenter(300, 700, 1000))   // centred subtitle
		assertFalse(SubtitleFilter.offCenter(50, 950, 1000))    // long subtitle
		assertFalse(SubtitleFilter.offCenter(420, 640, 1000))   // short subtitle, a bit off
		assertTrue(SubtitleFilter.offCenter(0, 200, 1000))      // text in the left corner
		assertTrue(SubtitleFilter.offCenter(780, 1000, 1000))   // text in the right corner
		assertTrue(SubtitleFilter.offCenter(100, 450, 1000))    // left of centre
	}

	@Test fun change() {
		val dark = IntArray(128 * 24) { 30 }
		val shortWord = dark.copyOf().also { for(i in 0 until 6) it[12 * 128 + 60 + i] = 230 } // "Yes." in the middle
		val noise = dark.copyOf().also { for(i in it.indices step 7) it[i] = 33 }
		assertTrue(SubtitleFilter.changed(dark, shortWord))
		assertFalse(SubtitleFilter.changed(dark, noise))
		assertFalse(SubtitleFilter.changed(dark, dark))
	}

	@Test fun small() {
		assertTrue(SubtitleFilter.tooSmall("SAN ANDREAS", 12, 40))
		assertFalse(SubtitleFilter.tooSmall("Get in the car!", 38, 40))
		assertFalse(SubtitleFilter.tooSmall("This is a long sentence that wraps", 20, 40))
	}

	@Test fun claudeReplies() {
		assertTrue(SubtitleFilter.acceptTranslation("תמסור את הכספת לפליפה", "Deliver the safe to Felipe"))
		assertTrue(SubtitleFilter.acceptTranslation("לא!", "No!"))
		assertTrue(SubtitleFilter.acceptTranslation("פרנקלין, בוא ל-Grove Street", "Franklin, come to Grove Street"))
		assertFalse(SubtitleFilter.acceptTranslation("SKIP", "Deliar tba cafo foBelin"))
		assertFalse(SubtitleFilter.acceptTranslation("The OCR text \"Deliar tba cafo foBelin\" is garbled and doesn't form a recognizable English line. Could you send the line again?", "Deliar tba cafo foBelin"))
		assertFalse(SubtitleFilter.acceptTranslation("The line looks garbled. Given the context, the most likely original is \"Deliver to the safe house, Felix\" or similar. Hebrew rendering:\nלמחסן, פליקס: תביא אותו לשם", "Delivor tbô cafo toFelin"))
		assertFalse(SubtitleFilter.acceptTranslation("לא ברור מה כתוב כאן, אולי הכוונה היא שצריך להביא את הכספת לפליפה אבל אני לא בטוח בכלל מה המשפט", "Go"))
	}

	@Test fun objectiveShownOnce() {
		val m = ShownMemory()
		val obj = "Deliver the safe to Felipe"
		assertFalse(m.isRepeat(obj, 0))
		m.shown(listOf(obj), 0)
		assertFalse(m.isRepeat(obj, 500))               // still on screen: keep showing it
		m.cleared()                                      // our subtitle covered it, it "disappeared"
		assertTrue(m.isRepeat(obj, 2000))                // read again: not shown again
		assertTrue(m.isRepeat("Deliver tha safe to Felipe", 60_000)) // OCR noise is the same line
		assertFalse(m.isRepeat("Get in the car, now!", 2000))        // new dialogue is shown
		assertFalse(m.isRepeat("Go!", 2000))             // short lines are said again and again
		m.shown(listOf("Go!"), 3000); m.cleared()
		assertFalse(m.isRepeat("Go!", 4000))
		assertFalse(m.isRepeat(obj, 3 * 60_000L + 1))    // after 3 minutes it may come back once
	}
}
