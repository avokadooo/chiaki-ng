// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

/*
 * Reads frames from a USB HDMI capture card (a UVC "webcam") through libuvc / libusb.
 * Android hands us an already-permitted file descriptor (UsbDeviceConnection), which is wrapped
 * without device discovery. The newest frame is kept in a buffer; Kotlin copies it out when it wants one.
 */

#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <android/log.h>

#include <libusb.h>
#include <libuvc/libuvc.h>

#define TAG "UvcCapture"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

#define FMT_MJPEG 1
#define FMT_YUYV 2
#define FMT_NV12 3

typedef struct
{
	uvc_context_t *ctx;
	uvc_device_handle_t *devh;
	int streaming;
	pthread_mutex_t mutex;
	uint8_t *buf;
	size_t buf_cap;
	size_t buf_len;
	int width, height, format, fps;
	long long frames;
	char info[256];
} UvcCapture;

static char g_last_error[256];

static void set_error(const char *what, int err)
{
	snprintf(g_last_error, sizeof(g_last_error), "%s: %s (%d)", what, uvc_strerror(err), err);
	LOGW("%s", g_last_error);
}

static int our_format(enum uvc_frame_format f)
{
	switch(f)
	{
		case UVC_FRAME_FORMAT_MJPEG: return FMT_MJPEG;
		case UVC_FRAME_FORMAT_YUYV: return FMT_YUYV;
		case UVC_FRAME_FORMAT_NV12: return FMT_NV12;
		default: return 0;
	}
}

static void frame_cb(uvc_frame_t *frame, void *user)
{
	UvcCapture *cap = user;
	if(!frame->data || frame->data_bytes == 0)
		return;
	pthread_mutex_lock(&cap->mutex);
	if(cap->buf_cap < frame->data_bytes)
	{
		uint8_t *nb = realloc(cap->buf, frame->data_bytes);
		if(!nb)
		{
			pthread_mutex_unlock(&cap->mutex);
			return;
		}
		cap->buf = nb;
		cap->buf_cap = frame->data_bytes;
	}
	memcpy(cap->buf, frame->data, frame->data_bytes);
	cap->buf_len = frame->data_bytes;
	cap->width = (int)frame->width;
	cap->height = (int)frame->height;
	int f = our_format(frame->frame_format);
	if(f)
		cap->format = f;
	cap->frames++;
	pthread_mutex_unlock(&cap->mutex);
}

typedef struct
{
	enum uvc_frame_format format;
	int width, height, fps;
	int score;
} Candidate;

/* Higher is better: MJPEG first (small over USB 2), 1080p, then 720p, not wider than 1920. */
static int score_of(enum uvc_frame_format format, int w, int h)
{
	if(w > 1920 || h > 1080 || w < 640)
		return -1;
	int s = 0;
	if(format == UVC_FRAME_FORMAT_MJPEG) s += 1000;
	else if(format == UVC_FRAME_FORMAT_YUYV) s += 500;
	else if(format == UVC_FRAME_FORMAT_NV12) s += 400;
	else return -1;
	if(w == 1920 && h == 1080) s += 300;
	else if(w == 1280 && h == 720) s += 250;
	s += w / 20;
	return s;
}

#define MAX_CANDIDATES 64

static int collect_candidates(uvc_device_handle_t *devh, Candidate *out)
{
	int n = 0;
	for(const uvc_format_desc_t *fmt = uvc_get_format_descs(devh); fmt; fmt = fmt->next)
	{
		enum uvc_frame_format ff;
		if(fmt->bDescriptorSubtype == UVC_VS_FORMAT_MJPEG)
			ff = UVC_FRAME_FORMAT_MJPEG;
		else if(fmt->bDescriptorSubtype == UVC_VS_FORMAT_UNCOMPRESSED)
			ff = uvc_frame_format_for_guid((uint8_t *)fmt->guidFormat);
		else
			continue;
		for(const uvc_frame_desc_t *fr = fmt->frame_descs; fr; fr = fr->next)
		{
			int sc = score_of(ff, fr->wWidth, fr->wHeight);
			if(sc < 0 || n >= MAX_CANDIDATES)
				continue;
			uint32_t interval = fr->dwDefaultFrameInterval;
			int fps = interval ? (int)(10000000 / interval) : 30;
			if(fps <= 0) fps = 30;
			out[n].format = ff;
			out[n].width = fr->wWidth;
			out[n].height = fr->wHeight;
			out[n].fps = fps;
			out[n].score = sc;
			n++;
		}
	}
	// best first
	for(int i = 0; i < n; i++)
		for(int j = i + 1; j < n; j++)
			if(out[j].score > out[i].score)
			{
				Candidate t = out[i];
				out[i] = out[j];
				out[j] = t;
			}
	return n;
}

JNIEXPORT jlong JNICALL Java_com_metallic_chiaki_lib_UvcCapture_nativeOpen(JNIEnv *env, jclass clazz, jint fd)
{
	g_last_error[0] = '\0';
	// Android apps cannot scan /dev/bus/usb: only wrap the descriptor we were given.
	libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY, NULL);

	UvcCapture *cap = calloc(1, sizeof(UvcCapture));
	if(!cap)
		return 0;
	pthread_mutex_init(&cap->mutex, NULL);

	uvc_error_t err = uvc_init(&cap->ctx, NULL);
	if(err != UVC_SUCCESS)
	{
		set_error("uvc_init", err);
		free(cap);
		return 0;
	}
	err = uvc_wrap(fd, cap->ctx, &cap->devh);
	if(err != UVC_SUCCESS)
	{
		set_error("uvc_wrap", err);
		uvc_exit(cap->ctx);
		free(cap);
		return 0;
	}

	Candidate cands[MAX_CANDIDATES];
	int n = collect_candidates(cap->devh, cands);
	if(n == 0)
		snprintf(g_last_error, sizeof(g_last_error), "no usable video format");
	for(int i = 0; i < n; i++)
	{
		Candidate *c = &cands[i];
		uvc_stream_ctrl_t ctrl;
		int fps = c->fps > 30 ? 30 : c->fps;
		err = uvc_get_stream_ctrl_format_size(cap->devh, &ctrl, c->format, c->width, c->height, fps);
		if(err != UVC_SUCCESS)
			err = uvc_get_stream_ctrl_format_size(cap->devh, &ctrl, c->format, c->width, c->height, c->fps);
		if(err != UVC_SUCCESS)
		{
			set_error("stream_ctrl", err);
			continue;
		}
		err = uvc_start_streaming(cap->devh, &ctrl, frame_cb, cap, 0);
		if(err != UVC_SUCCESS)
		{
			// often: not enough USB bandwidth for this mode (USB 2 port): try the next, smaller one
			set_error("start_streaming", err);
			continue;
		}
		cap->streaming = 1;
		cap->format = our_format(c->format);
		cap->width = c->width;
		cap->height = c->height;
		cap->fps = fps;
		snprintf(cap->info, sizeof(cap->info), "%s %dx%d@%d",
				c->format == UVC_FRAME_FORMAT_MJPEG ? "MJPEG" : (c->format == UVC_FRAME_FORMAT_YUYV ? "YUYV" : "NV12"),
				c->width, c->height, fps);
		LOGI("Streaming %s", cap->info);
		g_last_error[0] = '\0';
		return (jlong)(intptr_t)cap;
	}

	uvc_close(cap->devh);
	uvc_exit(cap->ctx);
	pthread_mutex_destroy(&cap->mutex);
	free(cap);
	return 0;
}

JNIEXPORT jstring JNICALL Java_com_metallic_chiaki_lib_UvcCapture_nativeLastError(JNIEnv *env, jclass clazz)
{
	return (*env)->NewStringUTF(env, g_last_error);
}

JNIEXPORT jstring JNICALL Java_com_metallic_chiaki_lib_UvcCapture_nativeInfo(JNIEnv *env, jclass clazz, jlong handle)
{
	UvcCapture *cap = (UvcCapture *)(intptr_t)handle;
	return (*env)->NewStringUTF(env, cap ? cap->info : "");
}

/* Fills meta = {format, width, height, frames(low 31 bits)}; returns the frame size, 0 if none yet, or -size when out is too small. */
JNIEXPORT jint JNICALL Java_com_metallic_chiaki_lib_UvcCapture_nativeGrab(JNIEnv *env, jclass clazz, jlong handle, jbyteArray out, jintArray meta)
{
	UvcCapture *cap = (UvcCapture *)(intptr_t)handle;
	if(!cap)
		return 0;
	jint result;
	pthread_mutex_lock(&cap->mutex);
	jint m[4] = { cap->format, cap->width, cap->height, (jint)(cap->frames & 0x7fffffff) };
	if(cap->buf_len == 0)
		result = 0;
	else if((size_t)(*env)->GetArrayLength(env, out) < cap->buf_len)
		result = -(jint)cap->buf_len;
	else
	{
		(*env)->SetByteArrayRegion(env, out, 0, (jsize)cap->buf_len, (const jbyte *)cap->buf);
		result = (jint)cap->buf_len;
	}
	pthread_mutex_unlock(&cap->mutex);
	(*env)->SetIntArrayRegion(env, meta, 0, 4, m);
	return result;
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_lib_UvcCapture_nativeClose(JNIEnv *env, jclass clazz, jlong handle)
{
	UvcCapture *cap = (UvcCapture *)(intptr_t)handle;
	if(!cap)
		return;
	if(cap->streaming)
		uvc_stop_streaming(cap->devh);
	uvc_close(cap->devh);
	uvc_exit(cap->ctx);
	pthread_mutex_destroy(&cap->mutex);
	free(cap->buf);
	free(cap);
}
