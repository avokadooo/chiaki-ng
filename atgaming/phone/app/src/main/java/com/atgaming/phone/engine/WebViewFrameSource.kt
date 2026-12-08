package com.atgaming.phone.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.util.Base64
import android.util.Log
import android.webkit.WebView

/**
 * Reads the subtitle strip from the game video playing inside a web page (Xbox remote play on xbox.com).
 * A small script draws the largest playing <video> onto a canvas, crops the strip and returns it as a JPEG.
 * The video stays muted: the sound comes from the TV.
 */
class WebViewFrameSource(private val webView: WebView) : FrameSource
{
	companion object
	{
		private const val TAG = "WebViewFrameSource"
		private const val MAX_WIDTH = 1000

		private const val GRAB_JS = """
(function(l,t,r,b,maxW){
  if(!window.__atGrab){
    window.__atGrab=function(l,t,r,b,maxW){
      var vs=document.querySelectorAll('video'),v=null,best=0;
      for(var i=0;i<vs.length;i++){var x=vs[i];var a=x.videoWidth*x.videoHeight;
        if(x.readyState>=2&&a>best){best=a;v=x;}}
      for(var j=0;j<vs.length;j++){vs[j].muted=true;}
      var au=document.querySelectorAll('audio');for(var k=0;k<au.length;k++){au[k].muted=true;}
      if(!v)return '';
      var vw=v.videoWidth,vh=v.videoHeight;
      var sx=Math.round(l*vw),sy=Math.round(t*vh),sw=Math.round((r-l)*vw),sh=Math.round((b-t)*vh);
      if(sw<8||sh<8)return '';
      var sc=Math.min(1,maxW/sw),dw=Math.round(sw*sc),dh=Math.round(sh*sc);
      var c=window.__atCanvas||(window.__atCanvas=document.createElement('canvas'));
      if(c.width!==dw)c.width=dw; if(c.height!==dh)c.height=dh;
      c.getContext('2d').drawImage(v,sx,sy,sw,sh,0,0,dw,dh);
      window.__atSize=vw+'x'+vh;
      return c.toDataURL('image/jpeg',0.85);
    };
  }
  return window.__atGrab(l,t,r,b,maxW);
})(%f,%f,%f,%f,%d)"""
	}

	override val name = "xbox-web"
	@Volatile override var frameCount = 0L
		private set
	/** True once a playing video was found on the page. */
	@Volatile var videoFound = false
		private set
	@Volatile private var released = false

	override fun request(region: SubtitleRegion, handler: Handler, callback: (Bitmap?) -> Unit)
	{
		if(released) { handler.post { callback(null) }; return }
		val js = String.format(java.util.Locale.US, GRAB_JS, region.left, region.top, region.right, region.bottom, MAX_WIDTH)
		webView.post {
			if(released) { handler.post { callback(null) }; return@post }
			try
			{
				webView.evaluateJavascript(js) { result -> handler.post { callback(decode(result)) } }
			}
			catch(e: Exception)
			{
				Log.w(TAG, "evaluateJavascript failed", e)
				handler.post { callback(null) }
			}
		}
	}

	private fun decode(result: String?): Bitmap?
	{
		// the result is a JSON string: "data:image/jpeg;base64,...."
		val s = result?.trim()?.removeSurrounding("\"") ?: return null
		val comma = s.indexOf("base64,")
		if(comma < 0) { videoFound = false; return null }
		return try
		{
			val bytes = Base64.decode(s.substring(comma + 7), Base64.DEFAULT)
			val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
			if(bmp != null) { frameCount++; videoFound = true }
			bmp
		}
		catch(e: Exception)
		{
			Log.w(TAG, "Bad frame", e)
			null
		}
	}

	override fun release()
	{
		released = true
	}
}
