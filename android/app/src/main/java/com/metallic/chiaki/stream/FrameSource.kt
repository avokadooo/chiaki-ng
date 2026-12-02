// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import kotlin.math.max
import kotlin.math.min

/** Region of the frame that holds the subtitles, as fractions of width / height. */
data class SubtitleRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Delivers the subtitle strip of the latest decoded frame as a bitmap.
 * [request] calls back on [handler] with the strip, or null if no frame could be read.
 */
interface FrameSource
{
	val name: String
	/** Frames seen so far (for diagnostics). */
	val frameCount: Long
	fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	fun release() {}
}

private fun reuse(old: Bitmap?, w: Int, h: Int): Bitmap =
	if(old != null && !old.isRecycled && old.width == w && old.height == h) old
	else
	{
		old?.recycle()
		Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	}

/** Copies the whole frame out of a SurfaceView's buffer with PixelCopy, then crops. */
class SurfaceViewFrameSource(private val surfaceView: SurfaceView, frameWidth: Int, frameHeight: Int) : FrameSource
{
	override val name = "PixelCopy"
	@Volatile override var frameCount = 0L
		private set

	private val frameW: Int
	private val frameH: Int
	init
	{
		val fw = if(frameWidth > 0) frameWidth else 1280
		val fh = if(frameHeight > 0) frameHeight else 720
		val scale = min(1f, 1920f / fw)
		frameW = max(16, (fw * scale).toInt())
		frameH = max(9, (fh * scale).toInt())
	}
	private var frame: Bitmap? = null
	private var strip: Bitmap? = null

	override fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	{
		if(surfaceView.width <= 0 || surfaceView.height <= 0 || !surfaceView.holder.surface.isValid)
		{
			callback(null)
			return
		}
		val f = reuse(frame, frameW, frameH).also { frame = it }
		try
		{
			PixelCopy.request(surfaceView, f, { result ->
				if(result == PixelCopy.SUCCESS)
				{
					frameCount++
					callback(crop(f, region))
				}
				else
					callback(null)
			}, handler)
		}
		catch(e: Exception)
		{
			Log.w("FrameSource", "PixelCopy failed", e)
			callback(null)
		}
	}

	private fun crop(f: Bitmap, region: SubtitleRegion): Bitmap
	{
		val src = Rect((f.width * region.left).toInt(), (f.height * region.top).toInt(),
			(f.width * region.right).toInt(), (f.height * region.bottom).toInt())
		val w = max(1, src.width())
		val h = max(1, src.height())
		val s = reuse(strip, w, h).also { strip = it }
		Canvas(s).drawBitmap(f, src, Rect(0, 0, w, h), null)
		return s
	}
}

/**
 * The decoder renders straight into an ImageReader (YUV). The luma plane of the subtitle strip is
 * turned into a grey bitmap: no GPU readback, works even where PixelCopy returns black.
 */
class ImageReaderFrameSource(width: Int, height: Int) : FrameSource
{
	override val name = "ImageReader"
	@Volatile override var frameCount = 0L
		private set

	private val thread = HandlerThread("subtitle-frames").apply { start() }
	private val readerHandler = Handler(thread.looper)
	private val reader = ImageReader.newInstance(max(16, width), max(16, height), ImageFormat.YUV_420_888, 3)
	val surface: Surface get() = reader.surface

	private val lock = Object()
	private var pending: Triple<SubtitleRegion, Handler, (Bitmap?) -> Unit>? = null
	private var strip: Bitmap? = null
	private var pixels = IntArray(0)

	init
	{
		reader.setOnImageAvailableListener({ r ->
			val image = try { r.acquireLatestImage() } catch(e: Exception) { null } ?: return@setOnImageAvailableListener
			try
			{
				frameCount++
				val req = synchronized(lock) { pending.also { pending = null } } ?: return@setOnImageAvailableListener
				val bmp = try { lumaStrip(image, req.first) } catch(e: Exception) { Log.w("FrameSource", "luma copy failed", e); null }
				req.second.post { req.third(bmp) }
			}
			finally
			{
				image.close()
			}
		}, readerHandler)
	}

	override fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	{
		// served by the next frame the decoder delivers (several per second)
		synchronized(lock) { pending = Triple(region, handler, callback) }
	}

	private fun lumaStrip(image: android.media.Image, region: SubtitleRegion): Bitmap
	{
		val plane = image.planes[0]
		val buf = plane.buffer
		val rowStride = plane.rowStride
		val pixStride = plane.pixelStride
		val iw = image.width
		val ih = image.height
		val x0 = (iw * region.left).toInt()
		val y0 = (ih * region.top).toInt()
		val w = max(1, (iw * region.right).toInt() - x0)
		val h = max(1, (ih * region.bottom).toInt() - y0)
		if(pixels.size != w * h) pixels = IntArray(w * h)
		val row = ByteArray(rowStride)
		for(y in 0 until h)
		{
			val pos = (y0 + y) * rowStride
			buf.position(pos)
			val len = min(rowStride, buf.remaining())
			buf.get(row, 0, len)
			val base = y * w
			for(x in 0 until w)
			{
				val i = (x0 + x) * pixStride
				val l = if(i < len) row[i].toInt() and 0xFF else 0
				pixels[base + x] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
			}
		}
		val s = reuse(strip, w, h).also { strip = it }
		s.setPixels(pixels, 0, w, 0, 0, w, h)
		return s
	}

	override fun release()
	{
		reader.setOnImageAvailableListener(null, null)
		reader.close()
		thread.quitSafely()
	}
}
