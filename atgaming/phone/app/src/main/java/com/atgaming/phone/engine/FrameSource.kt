package com.atgaming.phone.engine

import android.graphics.Bitmap
import android.os.Handler

/** Region of the frame that holds the subtitles, as fractions of width / height. */
data class SubtitleRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Delivers the subtitle strip of the latest frame as a bitmap.
 * [request] calls back on [handler] with the strip, or null if no frame could be read.
 */
interface FrameSource
{
	val name: String
	/** Frames read so far (for diagnostics). */
	val frameCount: Long
	fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	fun release() {}
}
