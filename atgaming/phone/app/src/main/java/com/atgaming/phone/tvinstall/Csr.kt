package com.atgaming.phone.tvinstall

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.Signature

/**
 * Builds the two PKCS#10 certificate requests Samsung's developer CA signs (author + distributor),
 * with a tiny DER encoder (no BouncyCastle). Field layout matches Tizen Studio / Apps2Samsung:
 *  - author:      C, ST, L, O, OU empty, CN=<name>
 *  - distributor: CN=TizenSDK, OU, O, L, ST, C empty, emailAddress=<email>,
 *                 subjectAltName = URN:tizen:packageid=, URN:tizen:deviceid=<DUID>…
 */
object Csr
{
	private const val OID_C = "2.5.4.6"
	private const val OID_ST = "2.5.4.8"
	private const val OID_L = "2.5.4.7"
	private const val OID_O = "2.5.4.10"
	private const val OID_OU = "2.5.4.11"
	private const val OID_CN = "2.5.4.3"
	private const val OID_EMAIL = "1.2.840.113549.1.9.1"
	private const val OID_SHA256_RSA = "1.2.840.113549.1.1.11"
	private const val OID_EXT_REQUEST = "1.2.840.113549.1.9.14"
	private const val OID_SAN = "2.5.29.17"

	fun author(keys: KeyPair, name: String): String =
		pem(request(keys, name(listOf(OID_C to "", OID_ST to "", OID_L to "", OID_O to "", OID_OU to "", OID_CN to name)), null))

	fun distributor(keys: KeyPair, email: String, duids: List<String>): String
	{
		val subject = name(listOf(OID_CN to "TizenSDK", OID_OU to "", OID_O to "", OID_L to "", OID_ST to "", OID_C to "", OID_EMAIL to email))
		val uris = listOf("URN:tizen:packageid=") + duids.map { "URN:tizen:deviceid=$it" }
		val generalNames = Der.seq(*uris.map { Der.tlv(0x86, it.toByteArray(Charsets.US_ASCII)) }.toTypedArray())
		val extension = Der.seq(Der.oid(OID_SAN), Der.tlv(0x04, generalNames))
		val extensions = Der.seq(extension)
		val attribute = Der.seq(Der.oid(OID_EXT_REQUEST), Der.set(extensions))
		return pem(request(keys, subject, attribute))
	}

	private fun name(parts: List<Pair<String, String>>): ByteArray =
		Der.seq(*parts.map { (oid, value) ->
			val str = when(oid)
			{
				OID_C -> Der.tlv(0x13, value.toByteArray(Charsets.US_ASCII))      // PrintableString
				OID_EMAIL -> Der.tlv(0x16, value.toByteArray(Charsets.US_ASCII))  // IA5String
				else -> Der.tlv(0x0C, value.toByteArray(Charsets.UTF_8))          // UTF8String
			}
			Der.set(Der.seq(Der.oid(oid), str))
		}.toTypedArray())

	private fun request(keys: KeyPair, subject: ByteArray, attribute: ByteArray?): ByteArray
	{
		val parts = mutableListOf(Der.tlv(0x02, byteArrayOf(0)), subject, keys.public.encoded)
		if(attribute != null) parts.add(Der.tlv(0xA0, attribute)) // [0] IMPLICIT SET OF Attribute
		val info = Der.seq(*parts.toTypedArray())
		val sig = Signature.getInstance("SHA256withRSA")
		sig.initSign(keys.private)
		sig.update(info)
		val algorithm = Der.seq(Der.oid(OID_SHA256_RSA), Der.tlv(0x05, ByteArray(0)))
		return Der.seq(info, algorithm, Der.tlv(0x03, byteArrayOf(0) + sig.sign()))
	}

	private fun pem(der: ByteArray): String
	{
		val b64 = B64.encode(der)
		val sb = StringBuilder("-----BEGIN CERTIFICATE REQUEST-----\n")
		var i = 0
		while(i < b64.length) { sb.append(b64, i, minOf(b64.length, i + 64)).append('\n'); i += 64 }
		return sb.append("-----END CERTIFICATE REQUEST-----\n").toString()
	}
}

/** Just enough DER for certificate requests. */
object Der
{
	fun tlv(tag: Int, content: ByteArray): ByteArray
	{
		val out = ByteArrayOutputStream()
		out.write(tag)
		val n = content.size
		when
		{
			n < 0x80 -> out.write(n)
			n < 0x100 -> { out.write(0x81); out.write(n) }
			n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xff) }
			else -> { out.write(0x83); out.write(n shr 16); out.write(n shr 8 and 0xff); out.write(n and 0xff) }
		}
		out.write(content)
		return out.toByteArray()
	}

	fun seq(vararg items: ByteArray) = tlv(0x30, concat(items))
	fun set(vararg items: ByteArray) = tlv(0x31, concat(items))

	fun oid(dotted: String): ByteArray
	{
		val p = dotted.split('.').map { it.toLong() }
		val out = ByteArrayOutputStream()
		out.write((p[0] * 40 + p[1]).toInt())
		for(v in p.drop(2))
		{
			val bytes = ArrayList<Int>()
			var x = v
			bytes.add((x and 0x7f).toInt())
			x = x shr 7
			while(x > 0) { bytes.add(((x and 0x7f) or 0x80).toInt()); x = x shr 7 }
			for(b in bytes.reversed()) out.write(b)
		}
		return tlv(0x06, out.toByteArray())
	}

	private fun concat(items: Array<out ByteArray>): ByteArray
	{
		val out = ByteArrayOutputStream()
		for(i in items) out.write(i)
		return out.toByteArray()
	}
}
