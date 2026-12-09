package com.atgaming.phone.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.Html
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.atgaming.phone.R

/** The page building blocks of the setup wizard (activity_setup.xml), for other step-by-step screens. */
class PageUi(private val a: Activity, val content: LinearLayout, val actions: LinearLayout)
{
	fun clear() { content.removeAllViews(); actions.removeAllViews() }

	fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
	fun lp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

	fun html(s: String): CharSequence = Html.fromHtml(s.replace("\n", "<br>"), Html.FROM_HTML_MODE_LEGACY)

	fun text(s: CharSequence, size: Float, color: Int, center: Boolean = false, bold: Boolean = false) = TextView(a).apply {
		text = s
		textSize = size
		setTextColor(a.getColor(color))
		setLineSpacing(0f, 1.2f)
		textDirection = View.TEXT_DIRECTION_RTL
		textAlignment = if(center) View.TEXT_ALIGNMENT_CENTER else View.TEXT_ALIGNMENT_VIEW_START
		if(center) gravity = Gravity.CENTER_HORIZONTAL
		if(bold) typeface = Typeface.DEFAULT_BOLD
	}

	fun title(s: String, center: Boolean = false) = text(s, 26f, R.color.at_text, center, bold = true).also { content.addView(it, lp()) }

	fun desc(s: CharSequence, center: Boolean = false) = text(s, 15f, R.color.at_text_secondary, center).also {
		content.addView(it, lp().apply { topMargin = dp(8); bottomMargin = dp(12) })
	}

	fun section(s: String) = text(s, 14f, R.color.at_text_secondary, bold = true).also {
		content.addView(it, lp().apply { topMargin = dp(20) })
	}

	fun card(child: View?): LinearLayout
	{
		val box = LinearLayout(a).apply {
			orientation = LinearLayout.VERTICAL
			setBackgroundResource(R.drawable.at_bg_input)
			setPadding(dp(16), dp(16), dp(16), dp(16))
		}
		child?.let { box.addView(it, lp()) }
		content.addView(box, lp().apply { topMargin = dp(8) })
		return box
	}

	fun note(s: CharSequence) = text(s, 15f, R.color.at_text).also {
		it.setBackgroundResource(R.drawable.at_bg_note)
		it.setPadding(dp(14), dp(12), dp(14), dp(12))
		content.addView(it, lp().apply { topMargin = dp(12) })
	}

	fun status(s: CharSequence, ok: Boolean) = text(s, 15f, if(ok) R.color.at_green else R.color.at_amber, bold = true).also {
		content.addView(it, lp().apply { topMargin = dp(14) })
	}

	fun numbered(n: Int, s: CharSequence)
	{
		val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
		row.addView(TextView(a).apply {
			text = n.toString()
			setTextColor(Color.WHITE)
			typeface = Typeface.DEFAULT_BOLD
			gravity = Gravity.CENTER
			setBackgroundResource(R.drawable.at_bg_logo)
		}, LinearLayout.LayoutParams(dp(30), dp(30)))
		row.addView(text(s, 16f, R.color.at_text), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
		content.addView(row, lp().apply { topMargin = dp(12) })
	}

	fun spinner(label: String)
	{
		card(null).apply {
			addView(ProgressBar(a).apply {
				isIndeterminate = true
				indeterminateTintList = ColorStateList.valueOf(a.getColor(R.color.at_cyan))
			}, LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL })
			addView(text(label, 16f, R.color.at_text, center = true), lp().apply { topMargin = dp(10) })
		}
	}

	fun choice(icon: Int, title: String, sub: String, badge: String? = null, badgeColor: Int = R.color.at_amber,
		enabled: Boolean = true, onClick: (() -> Unit)? = null): View
	{
		val card = LinearLayout(a).apply {
			orientation = LinearLayout.HORIZONTAL
			gravity = Gravity.CENTER_VERTICAL
			setBackgroundResource(R.drawable.at_bg_choice)
			setPadding(dp(16), dp(14), dp(16), dp(14))
			isEnabled = enabled
			if(!enabled) alpha = 0.55f
			isClickable = enabled && onClick != null
			isFocusable = isClickable
			onClick?.let { c -> setOnClickListener { c() } }
		}
		val frame = FrameLayout(a).apply { setBackgroundResource(R.drawable.at_bg_icon_circle) }
		frame.addView(ImageView(a).apply { setImageResource(icon) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
		card.addView(frame, LinearLayout.LayoutParams(dp(46), dp(46)))
		val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
		col.addView(text(title, 18f, R.color.at_text, bold = true))
		col.addView(text(sub, 13f, R.color.at_text_secondary))
		card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
		if(badge != null) card.addView(text(badge, 12f, badgeColor).apply {
			setBackgroundResource(R.drawable.at_bg_segment)
			setPadding(dp(10), dp(4), dp(10), dp(4))
		})
		content.addView(card, lp().apply { topMargin = dp(12) })
		return card
	}

	fun primary(s: String, onClick: () -> Unit) = button(s, R.drawable.at_bg_button, Color.WHITE, onClick)
	fun secondary(s: String, onClick: () -> Unit) = button(s, R.drawable.at_bg_button_secondary, a.getColor(R.color.at_text), onClick)

	private fun button(s: String, bg: Int, color: Int, onClick: () -> Unit): TextView
	{
		val v = TextView(a).apply {
			text = s
			textSize = 17f
			typeface = Typeface.DEFAULT_BOLD
			setTextColor(color)
			gravity = Gravity.CENTER
			setBackgroundResource(bg)
			isClickable = true
			isFocusable = true
			if(bg == R.drawable.at_bg_button) setShadowLayer(4f, 0f, 1f, 0x66000000)
			setOnClickListener { onClick() }
		}
		actions.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)).apply { topMargin = dp(10) })
		return v
	}

	fun textButton(s: String, onClick: () -> Unit)
	{
		val v = text(s, 15f, R.color.at_cyan, center = true).apply {
			gravity = Gravity.CENTER
			isClickable = true
			isFocusable = true
			setOnClickListener { onClick() }
		}
		actions.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(4) })
	}
}
