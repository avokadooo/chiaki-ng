package com.atgaming.phone.tvinstall

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Signs a Tizen web app (.wgt) the way the TV checks it (W3C widget signatures as used by Tizen):
 * author-signature.xml over every file, then signature1.xml (distributor) over every file plus
 * the author signature. RSA-SHA512, SHA-512 digests, exclusive C14N for SignedInfo, C14N 1.1 for
 * the properties object. Same layout as Tizen Studio and the MIT-licensed tizen-sdb signer.
 *
 * The XML is written directly in canonical form, so the bytes we sign are exactly the bytes
 * a verifier's canonicalizer produces.
 */
object WgtSigner
{
	class Identity(val key: PrivateKey, val chain: List<X509Certificate>) // leaf first, no root

	private const val DSIG = "http://www.w3.org/2000/09/xmldsig#"

	fun sign(files: List<Pair<String, ByteArray>>, author: Identity, distributor: Identity): ByteArray
	{
		val originals = files.filter { (name, _) ->
			val n = name.lowercase()
			!name.endsWith("/") && !n.endsWith("author-signature.xml") && !n.endsWith("signature1.xml")
		}
		val authorXml = signatureFile("AuthorSignature", "author", originals, author)
		val distributorXml = signatureFile("DistributorSignature", "distributor",
			listOf("author-signature.xml" to authorXml) + originals, distributor)

		val out = ByteArrayOutputStream()
		ZipOutputStream(out).use { zip ->
			fun put(name: String, data: ByteArray)
			{
				zip.putNextEntry(ZipEntry(name))
				zip.write(data)
				zip.closeEntry()
			}
			put("author-signature.xml", authorXml)
			put("signature1.xml", distributorXml)
			for((name, data) in originals) put(name, data)
		}
		return out.toByteArray()
	}

	private fun signatureFile(id: String, role: String, files: List<Pair<String, ByteArray>>, who: Identity): ByteArray
	{
		val props = StringBuilder()
			.append("<SignatureProperties xmlns:dsp=\"http://www.w3.org/2009/xmldsig-properties\">")
			.append(prop("profile", id, "Profile", "http://www.w3.org/ns/widgets-digsig#profile"))
			.append(prop("role", id, "Role", "http://www.w3.org/ns/widgets-digsig#role-$role"))
			.append(prop("identifier", id, "Identifier", null))
			.append("</SignatureProperties>")
			.toString()
		// canonical form of <Object Id="prop"> as a verifier sees it (it inherits the dsig namespace)
		val objectCanonical = "<Object xmlns=\"$DSIG\" Id=\"prop\">$props</Object>"

		val refs = StringBuilder()
		refs.append("<CanonicalizationMethod Algorithm=\"http://www.w3.org/2001/10/xml-exc-c14n#\"></CanonicalizationMethod>")
		refs.append("<SignatureMethod Algorithm=\"http://www.w3.org/2001/04/xmldsig-more#rsa-sha512\"></SignatureMethod>")
		for((name, data) in files)
		{
			refs.append("<Reference URI=\"").append(attr(name)).append("\">")
				.append("<DigestMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha512\"></DigestMethod>")
				.append("<DigestValue>").append(B64.encode(sha512(data))).append("</DigestValue>")
				.append("</Reference>")
		}
		refs.append("<Reference URI=\"#prop\">")
			.append("<Transforms><Transform Algorithm=\"http://www.w3.org/2006/12/xml-c14n11\"></Transform></Transforms>")
			.append("<DigestMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha512\"></DigestMethod>")
			.append("<DigestValue>").append(B64.encode(sha512(objectCanonical.toByteArray(Charsets.UTF_8)))).append("</DigestValue>")
			.append("</Reference>")
		val signedInfoCanonical = "<SignedInfo xmlns=\"$DSIG\">$refs</SignedInfo>"

		val sig = Signature.getInstance("SHA512withRSA")
		sig.initSign(who.key)
		sig.update(signedInfoCanonical.toByteArray(Charsets.UTF_8))
		val value = B64.encode(sig.sign())

		val certs = StringBuilder()
		for(c in who.chain)
			certs.append("<X509Certificate>\n").append(wrap76(B64.encode(c.encoded))).append("\n</X509Certificate>")

		val xml = "<Signature xmlns=\"$DSIG\" Id=\"$id\">" +
			"<SignedInfo>$refs</SignedInfo>" +
			"<SignatureValue>$value</SignatureValue>" +
			"<KeyInfo><X509Data>$certs</X509Data></KeyInfo>" +
			"<Object Id=\"prop\">$props</Object>" +
			"</Signature>"
		return xml.toByteArray(Charsets.UTF_8)
	}

	private fun prop(pid: String, target: String, child: String, uri: String?): String =
		"<SignatureProperty Id=\"$pid\" Target=\"#$target\">" +
			(if(uri != null) "<dsp:$child URI=\"$uri\"></dsp:$child>" else "<dsp:$child></dsp:$child>") +
			"</SignatureProperty>"

	private fun attr(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

	private fun sha512(b: ByteArray) = MessageDigest.getInstance("SHA-512").digest(b)

	private fun wrap76(s: String): String
	{
		val sb = StringBuilder()
		var i = 0
		while(i < s.length)
		{
			if(i > 0) sb.append('\n')
			sb.append(s, i, minOf(s.length, i + 76))
			i += 76
		}
		return sb.toString()
	}
}
