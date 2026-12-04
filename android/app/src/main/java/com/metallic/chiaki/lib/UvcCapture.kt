// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.lib

/** USB HDMI capture card (UVC) access, see cpp/uvc-capture.c. */
object UvcCapture
{
	const val FORMAT_MJPEG = 1
	const val FORMAT_YUYV = 2
	const val FORMAT_NV12 = 3

	init { System.loadLibrary("uvc-capture") }

	/** Opens the card behind an already-permitted USB file descriptor and starts streaming; 0 on failure. */
	@JvmStatic external fun nativeOpen(fd: Int): Long
	@JvmStatic external fun nativeLastError(): String
	/** e.g. "MJPEG 1920x1080@30" */
	@JvmStatic external fun nativeInfo(handle: Long): String
	/** Copies the newest frame into [out]; meta = {format, width, height, frames}. Returns its size, 0 if none, -size if [out] is too small. */
	@JvmStatic external fun nativeGrab(handle: Long, out: ByteArray, meta: IntArray): Int
	@JvmStatic external fun nativeClose(handle: Long)
}
