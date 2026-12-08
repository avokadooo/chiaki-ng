package com.atgaming.phone.tvinstall

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec

/**
 * Minimal client for Samsung's "sdb" (the Tizen flavour of adb) over TCP, port 26101.
 * A TV in developer mode accepts it only from the "Host PC IP" set on the TV, which is this phone.
 *
 * Blocking and one channel at a time, which is all the installer needs: shell commands,
 * the capability list and pushing a file (sync protocol).
 * Protocol details follow the MIT-licensed tizen-sdb project (github.com/PatrickSt1991/tizen-sdb).
 */
class SdbClient(private val host: String, private val port: Int = PORT, private val keyFile: File? = null) : Closeable
{
	companion object
	{
		const val PORT = 26101
		private const val CNXN = 0x4E584E43
		private const val AUTH = 0x48545541
		private const val OPEN = 0x4E45504F
		private const val OKAY = 0x59414B4F
		private const val WRTE = 0x45545257
		private const val CLSE = 0x45534C43
		private const val CLIENT_VERSION = 0x01000000
		private const val AUTH_TOKEN = 1
		private const val AUTH_SIGNATURE = 2
		private const val AUTH_PUBLICKEY = 3
		private const val SYNC_MAX_DATA = 64 * 1024
	}

	class Frame(val cmd: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

	private var socket: Socket? = null
	private lateinit var input: DataInputStream
	private lateinit var output: OutputStream
	private var maxData = 4096
	private var nextLocalId = 'a'.code
	var banner: String = ""
		private set

	// ---------------------------------------------------------------- connection

	fun connect(connectTimeoutMs: Int = 8000, readTimeoutMs: Int = 120_000)
	{
		var last: Exception? = null
		// Samsung's sdbd sometimes drops a fresh connection mid-handshake: retry on a new socket.
		for(attempt in 1..3)
		{
			try
			{
				connectOnce(connectTimeoutMs, readTimeoutMs)
				return
			}
			catch(e: Exception)
			{
				last = e
				closeQuietly()
				Thread.sleep(400)
			}
		}
		throw last ?: IOException("connect failed")
	}

	private fun connectOnce(connectTimeoutMs: Int, readTimeoutMs: Int)
	{
		val s = Socket()
		s.connect(InetSocketAddress(host, port), connectTimeoutMs)
		s.soTimeout = readTimeoutMs
		s.tcpNoDelay = true
		socket = s
		input = DataInputStream(s.getInputStream().buffered())
		output = s.getOutputStream()

		writeFrame(CNXN, CLIENT_VERSION, maxData, "host::sdb-net-client".toByteArray())
		var key: KeyPair? = null
		while(true)
		{
			val f = readFrame()
			when(f.cmd)
			{
				CNXN ->
				{
					if(f.arg1 > 0) maxData = minOf(maxData, f.arg1)
					banner = String(f.payload, Charsets.UTF_8).trimEnd('\u0000')
					return
				}
				AUTH ->
				{
					val k = key ?: loadOrCreateKey().also { key = it }
					when(f.arg0)
					{
						AUTH_TOKEN ->
						{
							val sig = Signature.getInstance("SHA1withRSA")
							sig.initSign(k.private)
							sig.update(f.payload)
							writeFrame(AUTH, AUTH_SIGNATURE, 0, sig.sign())
						}
						AUTH_PUBLICKEY ->
						{
							val text = B64.encode(adbPublicKey(k.public as RSAPublicKey)) + " atgaming@phone\u0000"
							writeFrame(AUTH, AUTH_PUBLICKEY, 0, text.toByteArray(Charsets.US_ASCII))
						}
						else -> throw IOException("unknown AUTH type ${f.arg0}")
					}
				}
				else -> throw IOException("expected CNXN or AUTH, got ${tag(f.cmd)}")
			}
		}
	}

	override fun close() = closeQuietly()

	private fun closeQuietly()
	{
		try { socket?.close() } catch(_: Exception) {}
		socket = null
	}

	// ---------------------------------------------------------------- frames

	private fun writeFrame(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0))
	{
		val buf = java.nio.ByteBuffer.allocate(24 + payload.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
		var sum = 0
		for(b in payload) sum += b.toInt() and 0xff
		buf.putInt(cmd).putInt(arg0).putInt(arg1).putInt(payload.size).putInt(sum).putInt(cmd.inv())
		buf.put(payload)
		output.write(buf.array())
		output.flush()
	}

	private fun readFrame(): Frame
	{
		val head = ByteArray(24)
		input.readFully(head)
		val b = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
		val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int; val sum = b.int; val magic = b.int
		if(magic != cmd.inv()) throw IOException("bad sdb frame magic")
		if(len < 0 || len > 1 shl 20) throw IOException("bad sdb frame length $len")
		val payload = ByteArray(len)
		input.readFully(payload)
		var s = 0
		for(x in payload) s += x.toInt() and 0xff
		if(s != sum) throw IOException("bad sdb frame checksum")
		return Frame(cmd, a0, a1, payload)
	}

	private fun tag(cmd: Int) = String(byteArrayOf(cmd.toByte(), (cmd shr 8).toByte(), (cmd shr 16).toByte(), (cmd shr 24).toByte()))

	// ---------------------------------------------------------------- channels

	/** One open stream to a device service ("shell:…", "sync:", "capability:"). */
	inner class Channel(private val localId: Int, private val remoteId: Int) : Closeable
	{
		private val pending = ArrayDeque<ByteArray>()
		private var closed = false
		private var current: ByteArray? = null
		private var cursor = 0

		/** Next chunk the device wrote, or null when the device closed the channel. */
		fun readChunk(): ByteArray?
		{
			pending.removeFirstOrNull()?.let { return it }
			if(closed) return null
			while(true)
			{
				val f = readFrame()
				if(f.arg1 != localId) continue // stray frame for an old channel
				when(f.cmd)
				{
					WRTE -> { writeFrame(OKAY, localId, remoteId); return f.payload }
					CLSE -> { closed = true; return null }
					OKAY -> {}
				}
			}
		}

		fun write(data: ByteArray)
		{
			var off = 0
			while(off < data.size)
			{
				val n = minOf(maxData, data.size - off)
				writeFrame(WRTE, localId, remoteId, data.copyOfRange(off, off + n))
				// wait for the OKAY acknowledging this chunk; keep anything the device writes meanwhile
				while(true)
				{
					val f = readFrame()
					if(f.arg1 != localId) continue
					when(f.cmd)
					{
						OKAY -> break
						WRTE -> { writeFrame(OKAY, localId, remoteId); pending.addLast(f.payload) }
						CLSE -> { closed = true; throw IOException("device closed the channel") }
					}
				}
				off += n
			}
		}

		fun readExactly(n: Int): ByteArray
		{
			val out = ByteArray(n)
			var pos = 0
			while(pos < n)
			{
				val c = current ?: (readChunk() ?: throw IOException("channel closed early")).also { current = it; cursor = 0 }
				val take = minOf(n - pos, c.size - cursor)
				System.arraycopy(c, cursor, out, pos, take)
				pos += take
				cursor += take
				if(cursor >= c.size) current = null
			}
			return out
		}

		fun readAll(): ByteArray
		{
			val out = ByteArrayOutputStream()
			current?.let { out.write(it, cursor, it.size - cursor); current = null }
			while(true) out.write(readChunk() ?: break)
			return out.toByteArray()
		}

		override fun close()
		{
			if(closed) return
			closed = true
			try { writeFrame(CLSE, localId, remoteId) } catch(_: Exception) {}
		}
	}

	fun open(service: String): Channel
	{
		val localId = nextLocalId++
		writeFrame(OPEN, localId, 0, (service + "\u0000").toByteArray(Charsets.UTF_8))
		while(true)
		{
			val f = readFrame()
			if(f.arg1 != localId) continue
			when(f.cmd)
			{
				OKAY -> return Channel(localId, f.arg0)
				CLSE -> throw IOException("TV refused '$service'")
				WRTE -> writeFrame(OKAY, localId, f.arg0) // early data before OKAY: unusual, acknowledge
			}
		}
	}

	// ---------------------------------------------------------------- services

	fun shell(command: String): String = open("shell:$command").use { String(it.readAll(), Charsets.UTF_8) }

	/** Runs a shell command, handing over each output line as it arrives. */
	fun shellLines(command: String, onLine: (String) -> Unit)
	{
		open("shell:$command").use { ch ->
			val sb = StringBuilder()
			while(true)
			{
				val chunk = ch.readChunk() ?: break
				sb.append(String(chunk, Charsets.UTF_8))
				var nl = sb.indexOfAny(charArrayOf('\n', '\r'))
				while(nl >= 0)
				{
					val line = sb.substring(0, nl).trim()
					sb.delete(0, nl + 1)
					if(line.isNotEmpty()) onLine(line)
					nl = sb.indexOfAny(charArrayOf('\n', '\r'))
				}
			}
			val rest = sb.toString().trim()
			if(rest.isNotEmpty()) onLine(rest)
		}
	}

	/** Device facts: platform_version, sdk_toolpath, … */
	fun capability(): Map<String, String>
	{
		val raw = open("capability:").use { it.readAll() }
		if(raw.size < 2) return emptyMap()
		// the first two bytes are a length prefix; the rest is "key:value" lines
		val text = String(raw, 2, raw.size - 2, Charsets.UTF_8)
		val map = LinkedHashMap<String, String>()
		for(line in text.split('\n'))
		{
			val i = line.indexOf(':')
			if(i <= 0) continue
			map[line.substring(0, i).trim()] = line.substring(i + 1).trim()
		}
		return map
	}

	/** Pushes [data] to [remotePath] on the TV (sync protocol, like `sdb push`). */
	fun push(data: ByteArray, remotePath: String, progress: ((Int) -> Unit)? = null)
	{
		open("sync:").use { ch ->
			ch.write(syncPacket("SEND", remotePath.toByteArray(Charsets.UTF_8)))
			var off = 0
			while(off < data.size)
			{
				val n = minOf(SYNC_MAX_DATA, data.size - off)
				ch.write(syncPacket("DATA", data.copyOfRange(off, off + n)))
				off += n
				progress?.invoke((off * 100L / data.size).toInt())
			}
			val mtime = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
				.putInt((System.currentTimeMillis() / 1000).toInt()).array()
			ch.write(syncPacket("DONE", mtime))
			while(true)
			{
				val head = ch.readExactly(8)
				val id = String(head, 0, 4, Charsets.US_ASCII)
				val len = java.nio.ByteBuffer.wrap(head, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
				val body = if(len > 0) ch.readExactly(len) else ByteArray(0)
				when(id)
				{
					"OKAY" -> return
					"FAIL" -> throw IOException("push failed: " + String(body, Charsets.UTF_8))
				}
			}
		}
	}

	/** Reads a file from the TV, or null when it is not there. */
	fun pull(remotePath: String): ByteArray?
	{
		open("sync:").use { ch ->
			ch.write(syncPacket("RECV", remotePath.toByteArray(Charsets.UTF_8)))
			val out = ByteArrayOutputStream()
			while(true)
			{
				val head = ch.readExactly(8)
				val id = String(head, 0, 4, Charsets.US_ASCII)
				val len = java.nio.ByteBuffer.wrap(head, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
				val body = if(len > 0) ch.readExactly(len) else ByteArray(0)
				when(id)
				{
					"DATA" -> out.write(body)
					"DONE" -> return out.toByteArray()
					"FAIL" -> return null
					else -> throw IOException("unexpected sync reply $id")
				}
			}
		}
	}

	private fun syncPacket(id: String, payload: ByteArray): ByteArray
	{
		val b = java.nio.ByteBuffer.allocate(8 + payload.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
		b.put(id.toByteArray(Charsets.US_ASCII)).putInt(payload.size).put(payload)
		return b.array()
	}

	// ---------------------------------------------------------------- auth key (adb style)

	private fun loadOrCreateKey(): KeyPair
	{
		val kf = KeyFactory.getInstance("RSA")
		keyFile?.takeIf { it.exists() }?.let { f ->
			try
			{
				val priv = kf.generatePrivate(PKCS8EncodedKeySpec(f.readBytes())) as RSAPrivateCrtKey
				val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, priv.publicExponent))
				return KeyPair(pub, priv)
			}
			catch(_: Exception) {}
		}
		val gen = KeyPairGenerator.getInstance("RSA")
		gen.initialize(2048)
		val kp = gen.generateKeyPair()
		keyFile?.let { try { it.parentFile?.mkdirs(); it.writeBytes(kp.private.encoded) } catch(_: Exception) {} }
		return kp
	}

	/** Android's RSAPublicKey struct: words, n0inv, modulus LE, rr LE, exponent. */
	private fun adbPublicKey(pub: RSAPublicKey): ByteArray
	{
		val size = 256
		val n = pub.modulus
		val r32 = BigInteger.ONE.shiftLeft(32)
		val n0inv = r32.subtract(n.mod(r32).modInverse(r32))
		val rr = BigInteger.ONE.shiftLeft(size * 8).modPow(BigInteger.valueOf(2), n)
		val b = java.nio.ByteBuffer.allocate(4 + 4 + size + size + 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
		b.putInt(size / 4)
		b.putInt(n0inv.toInt())
		b.put(littleEndian(n, size))
		b.put(littleEndian(rr, size))
		b.putInt(pub.publicExponent.toInt())
		return b.array()
	}

	private fun littleEndian(v: BigInteger, size: Int): ByteArray
	{
		val be = v.toByteArray()
		val out = ByteArray(size)
		for(i in 0 until minOf(size, be.size)) out[i] = be[be.size - 1 - i]
		return out
	}
}
