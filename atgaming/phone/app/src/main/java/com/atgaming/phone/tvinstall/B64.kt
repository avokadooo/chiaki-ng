package com.atgaming.phone.tvinstall

/** Plain base64 (java.util.Base64 needs API 26; minSdk is 24). No line breaks. */
object B64
{
	private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

	fun encode(data: ByteArray): String
	{
		val sb = StringBuilder((data.size + 2) / 3 * 4)
		var i = 0
		while(i + 2 < data.size)
		{
			val n = (data[i].toInt() and 0xff shl 16) or (data[i + 1].toInt() and 0xff shl 8) or (data[i + 2].toInt() and 0xff)
			sb.append(A[n shr 18 and 63]).append(A[n shr 12 and 63]).append(A[n shr 6 and 63]).append(A[n and 63])
			i += 3
		}
		val rest = data.size - i
		if(rest == 1)
		{
			val n = data[i].toInt() and 0xff shl 16
			sb.append(A[n shr 18 and 63]).append(A[n shr 12 and 63]).append("==")
		}
		else if(rest == 2)
		{
			val n = (data[i].toInt() and 0xff shl 16) or (data[i + 1].toInt() and 0xff shl 8)
			sb.append(A[n shr 18 and 63]).append(A[n shr 12 and 63]).append(A[n shr 6 and 63]).append('=')
		}
		return sb.toString()
	}

	fun decode(text: String): ByteArray
	{
		val out = java.io.ByteArrayOutputStream(text.length * 3 / 4)
		var buf = 0
		var bits = 0
		for(c in text)
		{
			val v = A.indexOf(c)
			if(v < 0) continue // skips '=', whitespace, line breaks
			buf = (buf shl 6) or v
			bits += 6
			if(bits >= 8)
			{
				bits -= 8
				out.write(buf shr bits and 0xff)
			}
		}
		return out.toByteArray()
	}
}
