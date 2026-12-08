package com.atgaming.phone.tvinstall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Runs the real installer against a fake sdbd (scratch test, see tools/fake_sdbd.py) when
 * AT_SDB_TEST_DIR points at a folder with a certificate store and CA files. Skipped otherwise.
 */
class InstallerTest
{
	private val dir = System.getenv("AT_SDB_TEST_DIR")?.let { File(it) }

	@Test
	fun csrIsWellFormed()
	{
		val kp = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
		val pem = Csr.distributor(kp, "user@example.com", listOf("ABCDEF123456"))
		assertTrue(pem.startsWith("-----BEGIN CERTIFICATE REQUEST-----"))
		val out = File(System.getProperty("java.io.tmpdir"), "at-dist.csr")
		out.writeText(pem)
		File(System.getProperty("java.io.tmpdir"), "at-author.csr").writeText(Csr.author(kp, "ATgaming"))
	}

	@Test
	fun base64RoundTrip()
	{
		for(n in 0..40)
		{
			val b = ByteArray(n) { (it * 37 + n).toByte() }
			assertEquals(java.util.Base64.getEncoder().encodeToString(b), B64.encode(b))
			assertTrue(b.contentEquals(B64.decode(B64.encode(b))))
		}
	}

	@Test
	fun installAgainstFakeTv()
	{
		assumeTrue(dir != null)
		val d = dir!!
		val certs = SamsungCerts(File(d, "store"), File(d, "certs/authorca.pem").readBytes(), File(d, "certs/distca.pem").readBytes())
		val installer = TvInstaller("127.0.0.1", File(d, "sdbkey"))
		assertEquals("TESTDUID12345", installer.readDuid())
		assertTrue(certs.covers("TESTDUID12345"))

		val root = File(System.getenv("AT_TV_APP_DIR"))
		val files = root.walkTopDown().filter { it.isFile && it.name != "install-tv.bat" && !it.name.startsWith(".") }
			.map { it.relativeTo(root).path.replace('\\', '/') to it.readBytes() }.toList()
		val steps = ArrayList<String>()
		installer.install(files, certs) { s, p -> steps.add("$s:$p") }
		println(steps)
		assertTrue(steps.contains("INSTALL:100"))
		assertTrue(steps.last().startsWith("OPEN"))
	}
}
