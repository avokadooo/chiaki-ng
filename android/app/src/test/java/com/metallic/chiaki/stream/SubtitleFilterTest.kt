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

	@Test fun small() {
		assertTrue(SubtitleFilter.tooSmall("SAN ANDREAS", 12, 40))
		assertFalse(SubtitleFilter.tooSmall("Get in the car!", 38, 40))
		assertFalse(SubtitleFilter.tooSmall("This is a long sentence that wraps", 20, 40))
	}
}
