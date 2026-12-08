package com.atgaming.phone

import android.app.Activity
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.atgaming.phone.tv.SubtitleHub
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Asks once per TV: "Samsung TV wants to show subtitles – allow?" (remembered after that). */
class PairingPrompt(private val activity: Activity)
{
	private var dialog: AlertDialog? = null
	private val listener: () -> Unit = { check() }

	fun resume() { SubtitleHub.addListener(listener); check() }
	fun pause() { SubtitleHub.removeListener(listener); dialog?.dismiss(); dialog = null }

	private fun check()
	{
		val tv = SubtitleHub.pending ?: return
		if(dialog?.isShowing == true || activity.isFinishing) return
		dialog = MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.pair_title)
			.setMessage(activity.getString(R.string.pair_message, tv.name))
			.setPositiveButton(R.string.pair_allow) { _, _ -> SubtitleHub.approve(tv, true) }
			.setNegativeButton(R.string.pair_deny) { _, _ -> SubtitleHub.approve(tv, false) }
			.setCancelable(false)
			.showRtl()
	}
}

/** Shows the dialog right-to-left with the main button focused. */
fun MaterialAlertDialogBuilder.showRtl(): AlertDialog
{
	val d = create()
	d.setOnShowListener {
		d.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
		(d.getButton(AlertDialog.BUTTON_POSITIVE) ?: d.getButton(AlertDialog.BUTTON_NEGATIVE))?.requestFocus()
	}
	d.show()
	return d
}
