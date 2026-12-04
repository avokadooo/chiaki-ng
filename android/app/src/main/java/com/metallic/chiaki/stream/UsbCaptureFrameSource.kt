// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.metallic.chiaki.lib.UvcCapture
import kotlin.math.max
import kotlin.math.min

/**
 * Frames from a USB HDMI capture card with loop-out: the console's picture goes to the TV over HDMI as
 * usual, and a copy comes in over USB. No Remote Play involved.
 */
class UsbCaptureFrameSource private constructor(
	private val connection: UsbDeviceConnection,
	private val handle: Long) : FrameSource
{
	companion object
	{
		private const val TAG = "UsbCapture"

		// Standard JPEG Huffman tables (JPEG spec, annex K). Many capture cards send MJPEG frames without
		// them, which Android's decoder refuses: they are inserted before the scan when missing.
		private val STANDARD_DHT: ByteArray = (
			"ffc401a20000010501010101010100000000000000000102030405060708090a0b100002010303020403050504040000" +
			"017d01020300041105122131410613516107227114328191a1082342b1c11552d1f02433627282090a161718191a2526" +
			"2728292a3435363738393a434445464748494a535455565758595a636465666768696a737475767778797a8384858687" +
			"88898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9da" +
			"e1e2e3e4e5e6e7e8e9eaf1f2f3f4f5f6f7f8f9fa0100030101010101010101010000000000000102030405060708090a" +
			"0b1100020102040403040705040400010277000102031104052131061241510761711322328108144291a1b1c1092333" +
			"52f0156272d10a162434e125f11718191a262728292a35363738393a434445464748494a535455565758595a63646566" +
			"6768696a737475767778797a82838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9ba" +
			"c2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae2e3e4e5e6e7e8e9eaf2f3f4f5f6f7f8f9fa").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

		/** [jpeg] with the standard Huffman tables added if it has none; else null (use as is). */
		internal fun withHuffmanTables(jpeg: ByteArray, len: Int): ByteArray?
		{
			var i = 2
			while(i + 4 <= len)
			{
				if(jpeg[i] != 0xFF.toByte()) return null
				val marker = jpeg[i + 1].toInt() and 0xFF
				if(marker == 0xC4) return null // has its own tables
				if(marker == 0xDA)
				{
					val out = ByteArray(len + STANDARD_DHT.size)
					System.arraycopy(jpeg, 0, out, 0, i)
					System.arraycopy(STANDARD_DHT, 0, out, i, STANDARD_DHT.size)
					System.arraycopy(jpeg, i, out, i + STANDARD_DHT.size, len - i)
					return out
				}
				val segLen = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
				i += 2 + segLen
			}
			return null
		}

		/** The first USB device that has a video (UVC) interface. */
		fun findCaptureDevice(context: Context): UsbDevice?
		{
			val usb = context.getSystemService(UsbManager::class.java) ?: return null
			return usb.deviceList.values.firstOrNull { dev ->
				dev.deviceClass == UsbConstants.USB_CLASS_VIDEO ||
					(0 until dev.interfaceCount).any { dev.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO }
			}
		}

		/** Opens [device] (permission already granted). Returns the source, or an error message. */
		fun open(context: Context, device: UsbDevice): Pair<UsbCaptureFrameSource?, String>
		{
			val usb = context.getSystemService(UsbManager::class.java) ?: return null to "no USB"
			val connection = usb.openDevice(device) ?: return null to "openDevice failed"
			val handle = try { UvcCapture.nativeOpen(connection.fileDescriptor) } catch(e: Throwable) { Log.e(TAG, "open", e); 0L }
			if(handle == 0L)
			{
				val err = try { UvcCapture.nativeLastError() } catch(e: Throwable) { e.toString() }
				connection.close()
				return null to err
			}
			val source = UsbCaptureFrameSource(connection, handle)
			return source to UvcCapture.nativeInfo(handle)
		}
	}

	val info: String = UvcCapture.nativeInfo(handle)
	override val name = "USB[$info]"
	@Volatile override var frameCount = 0L
		private set

	private val thread = HandlerThread("usb-capture").apply { start() }
	private val handler = Handler(thread.looper)
	@Volatile private var released = false

	private var buffer = ByteArray(2 * 1920 * 1080)
	private val meta = IntArray(4)
	private var strip: Bitmap? = null
	private var pixels = IntArray(0)

	override fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	{
		this.handler.post {
			val bmp = if(released) null else try { grab(region) } catch(e: Exception) { Log.w(TAG, "grab failed", e); null }
			handler.post { callback(bmp) }
		}
	}

	private fun grab(region: SubtitleRegion): Bitmap?
	{
		var len = UvcCapture.nativeGrab(handle, buffer, meta)
		if(len < 0)
		{
			buffer = ByteArray(-len)
			len = UvcCapture.nativeGrab(handle, buffer, meta)
		}
		if(len <= 0) return null
		frameCount = meta[3].toLong()
		val format = meta[0]
		val w = meta[1]
		val h = meta[2]
		if(w <= 0 || h <= 0) return null
		val x0 = (w * region.left).toInt()
		val y0 = (h * region.top).toInt()
		val rw = max(1, (w * region.right).toInt() - x0)
		val rh = max(1, (h * region.bottom).toInt() - y0)
		return when(format)
		{
			UvcCapture.FORMAT_MJPEG -> decodeJpegRegion(len, Rect(x0, y0, x0 + rw, y0 + rh))
			UvcCapture.FORMAT_YUYV -> lumaStrip(w, x0, y0, rw, rh, bytesPerPixel = 2, rowStride = w * 2, lumaOffset = 0, len = len)
			UvcCapture.FORMAT_NV12 -> lumaStrip(w, x0, y0, rw, rh, bytesPerPixel = 1, rowStride = w, lumaOffset = 0, len = len)
			else -> null
		}
	}

	private fun decodeJpegRegion(len: Int, rect: Rect): Bitmap?
	{
		// only the subtitle strip is decoded, not the whole frame
		val fixed = withHuffmanTables(buffer, len)
		@Suppress("DEPRECATION")
		val decoder = (if(fixed != null) BitmapRegionDecoder.newInstance(fixed, 0, fixed.size, false)
			else BitmapRegionDecoder.newInstance(buffer, 0, len, false)) ?: return null
		return try
		{
			val r = Rect(rect.left, rect.top, min(rect.right, decoder.width), min(rect.bottom, decoder.height))
			decoder.decodeRegion(r, BitmapFactory.Options())
		}
		finally
		{
			decoder.recycle()
		}
	}

	private fun lumaStrip(w: Int, x0: Int, y0: Int, rw: Int, rh: Int, bytesPerPixel: Int, rowStride: Int, lumaOffset: Int, len: Int): Bitmap
	{
		if(pixels.size != rw * rh) pixels = IntArray(rw * rh)
		for(y in 0 until rh)
		{
			val rowBase = (y0 + y) * rowStride + lumaOffset
			val outBase = y * rw
			for(x in 0 until rw)
			{
				val i = rowBase + (x0 + x) * bytesPerPixel
				val l = if(i < len) buffer[i].toInt() and 0xFF else 0
				pixels[outBase + x] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
			}
		}
		val old = strip
		val s = if(old != null && old.width == rw && old.height == rh) old
			else Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888).also { strip = it }
		s.setPixels(pixels, 0, rw, 0, 0, rw, rh)
		return s
	}

	override fun release()
	{
		if(released) return
		released = true
		handler.post {
			try { UvcCapture.nativeClose(handle) } catch(e: Throwable) { Log.w(TAG, "close", e) }
			connection.close()
			thread.quitSafely()
		}
	}
}
