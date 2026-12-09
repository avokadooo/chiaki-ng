package com.atgaming.tv

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** Draws the phone's subtitle the same way in the app and in the overlay. */
object SubtitleStyle
{
	private const val KEY_OFFSET = "size_offset"

	fun sizeOffset(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt(KEY_OFFSET, 0)

	fun changeSize(c: Context, step: Int): Int
	{
		val v = (sizeOffset(c) + step).coerceIn(-24, 48)
		c.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt(KEY_OFFSET, v).apply()
		return v
	}

	/** [sub] sizes are in pixels of a 1080-line screen; [bottomPx] is set by the caller for overlays. */
	fun apply(view: TextView, sub: PhoneLink.Subtitle, screenHeight: Int, setBottom: (Int) -> Unit)
	{
		if(sub.text.isBlank()) { view.visibility = View.GONE; return }
		val scale = screenHeight / 1080f
		val px = ((sub.size + sizeOffset(view.context)) * scale).coerceAtLeast(20f)
		view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
		view.text = sub.text
		view.maxWidth = (screenHeight * 16 / 9 * 0.82f).toInt()
		if(sub.boxed)
		{
			view.setBackgroundResource(R.drawable.at_sub_box)
			view.setShadowLayer(0f, 0f, 0f, 0)
		}
		else
		{
			view.background = null
			view.setShadowLayer(px * 0.12f, px * 0.05f, px * 0.05f, Color.BLACK)
		}
		setBottom((screenHeight * sub.bottom / 100f).toInt())
		view.visibility = View.VISIBLE
	}

	fun bottomMargin(view: View, px: Int)
	{
		val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return
		if(lp.bottomMargin != px) { lp.bottomMargin = px; view.layoutParams = lp }
	}
}
