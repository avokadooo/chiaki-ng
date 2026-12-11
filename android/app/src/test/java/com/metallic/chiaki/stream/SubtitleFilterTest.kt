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
}
