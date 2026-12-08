package com.atgaming.phone.tvinstall

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec

/** What the Samsung account sign-in hands back (only the fields we use). */
data class SamsungAccount(val accessToken: String, val userId: String, val email: String)

/**
 * Samsung developer certificates for installing on the user's own TV:
 * one key pair, an author certificate and a distributor certificate that names the TV (DUID).
 * Created once through Samsung's developer CA with the user's Samsung account, then kept on the phone.
 */
class SamsungCerts(private val dir: File, private val authorCa: ByteArray, private val distributorCa: ByteArray)
{
	companion object
	{
		const val AUTHORS_V3 = "https://svdca.samsungqbe.com/apis/v3/authors"
		const val DISTRIBUTORS_V1 = "https://svdca.samsungqbe.com/apis/v1/distributors"
		const val DISTRIBUTORS_V3 = "https://svdca.samsungqbe.com/apis/v3/distributors"
	}

	private val keyFile get() = File(dir, "key.pk8")
	private val authorFile get() = File(dir, "author.cer")
	private val distributorFile get() = File(dir, "distributor.cer")
	private val duidsFile get() = File(dir, "duids.txt")
	val deviceProfileFile get() = File(dir, "device-profile.xml")

	/** DUIDs the current distributor certificate covers. */
	fun duids(): List<String> = if(duidsFile.exists()) duidsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() } else emptyList()

	fun covers(duid: String) = authorFile.exists() && distributorFile.exists() && keyFile.exists() && duid in duids()

	fun hasAuthor() = authorFile.exists() && keyFile.exists()

	/** Creates (or extends to [duid]) the certificates. Needs a fresh Samsung sign-in. */
	fun create(account: SamsungAccount, duid: String, progress: (String) -> Unit)
	{
		dir.mkdirs()
		val keys = loadKeys() ?: KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().also {
			keyFile.writeBytes(it.private.encoded)
			authorFile.delete()
		}
		if(!authorFile.exists())
		{
			progress("author")
			val cert = post(AUTHORS_V3, mapOf("access_token" to account.accessToken, "user_id" to account.userId, "platform" to "VD"),
				"author.csr", Csr.author(keys, "ATgaming").toByteArray())
			parseCerts(cert) // validate before saving
			authorFile.writeBytes(cert)
		}
		progress("distributor")
		val duids = (duids() + duid).distinct().takeLast(10)
		val csr = Csr.distributor(keys, account.email, duids).toByteArray()
		val fields = mapOf("access_token" to account.accessToken, "user_id" to account.userId,
			"privilege_level" to "public", "developer_type" to "Individual", "platform" to "VD")
		val profile = post(DISTRIBUTORS_V1, fields, "distributor.csr", csr)
		val cert = post(DISTRIBUTORS_V3, fields, "distributor.csr", csr)
		parseCerts(cert)
		deviceProfileFile.writeBytes(profile)
		distributorFile.writeBytes(cert)
		duidsFile.writeText(duids.joinToString("\n"))
	}

	fun authorIdentity(): WgtSigner.Identity = identity(authorFile, authorCa)
	fun distributorIdentity(): WgtSigner.Identity = identity(distributorFile, distributorCa)

	/** Certificates the TV will check against its clock. */
	fun notBefore(): Long = listOf(authorFile, distributorFile).maxOf { leaf(parseCerts(it.readBytes())).notBefore.time }

	private fun identity(file: File, ca: ByteArray): WgtSigner.Identity
	{
		val keys = loadKeys() ?: throw IOException("missing key")
		val certs = parseCerts(file.readBytes())
		val leaf = leaf(certs)
		val chain = mutableListOf(leaf)
		// the matching Samsung intermediate (never a self-signed root)
		val intermediates = certs.filter { it != leaf } + parseCerts(ca)
		intermediates.firstOrNull { it.subjectX500Principal == leaf.issuerX500Principal && it.subjectX500Principal != it.issuerX500Principal }
			?.let { chain.add(it) }
		return WgtSigner.Identity(keys.private, chain)
	}

	private fun leaf(certs: List<X509Certificate>) =
		certs.firstOrNull { it.basicConstraints < 0 } ?: certs.first()

	private fun parseCerts(bytes: ByteArray): List<X509Certificate>
	{
		val list = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(bytes)).map { it as X509Certificate }
		if(list.isEmpty()) throw IOException("Samsung returned no certificate")
		return list
	}

	private fun loadKeys(): KeyPair?
	{
		if(!keyFile.exists()) return null
		return try
		{
			val kf = KeyFactory.getInstance("RSA")
			val priv = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
			val pub = if(priv is RSAPrivateCrtKey) kf.generatePublic(RSAPublicKeySpec(priv.modulus, priv.publicExponent))
				else leaf(parseCerts(authorFile.readBytes())).publicKey
			KeyPair(pub, priv)
		}
		catch(e: Exception) { e.printStackTrace(); null }
	}

	private fun post(url: String, fields: Map<String, String>, fileName: String, file: ByteArray): ByteArray
	{
		val boundary = "----ATgaming" + System.nanoTime()
		val body = ByteArrayOutputStream()
		fun line(s: String) = body.write((s + "\r\n").toByteArray(Charsets.UTF_8))
		for((k, v) in fields)
		{
			line("--$boundary")
			line("Content-Disposition: form-data; name=\"$k\"")
			line("")
			line(v)
		}
		line("--$boundary")
		line("Content-Disposition: form-data; name=\"csr\"; filename=\"$fileName\"")
		line("Content-Type: application/octet-stream")
		line("")
		body.write(file)
		line("")
		line("--$boundary--")

		val conn = URL(url).openConnection() as HttpURLConnection
		conn.requestMethod = "POST"
		conn.doOutput = true
		conn.connectTimeout = 20_000
		conn.readTimeout = 30_000
		conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
		conn.outputStream.use { it.write(body.toByteArray()) }
		val code = conn.responseCode
		val bytes = (if(code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
		if(code !in 200..299)
			throw SamsungCertException(code, String(bytes, Charsets.UTF_8).take(300))
		return bytes
	}
}

class SamsungCertException(val code: Int, val body: String) : IOException("Samsung certificate server: HTTP $code $body")
