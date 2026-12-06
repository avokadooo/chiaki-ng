// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.metallic.chiaki.R
import com.metallic.chiaki.common.DiscoveredDisplayHost
import com.metallic.chiaki.common.DisplayHost
import com.metallic.chiaki.common.ManualDisplayHost
import com.metallic.chiaki.common.ext.inflate
import com.metallic.chiaki.databinding.ItemDisplayHostBinding
import com.metallic.chiaki.lib.DiscoveryHost

class DisplayHostDiffCallback(val old: List<DisplayHost>, val new: List<DisplayHost>): DiffUtil.Callback()
{
	override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) = (old[oldItemPosition] == new[newItemPosition])
	override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) = (old[oldItemPosition] == new[newItemPosition])
	override fun getOldListSize() = old.size
	override fun getNewListSize() = new.size
}

class DisplayHostRecyclerViewAdapter(
	val clickCallback: (DisplayHost) -> Unit,
	val longClickCallback: (DisplayHost) -> Unit
): RecyclerView.Adapter<DisplayHostRecyclerViewAdapter.ViewHolder>()
{
	var hosts: List<DisplayHost> = listOf()
		set(value)
		{
			val diff = DiffUtil.calculateDiff(DisplayHostDiffCallback(field, value))
			field = value
			diff.dispatchUpdatesTo(this)
		}

	class ViewHolder(val binding: ItemDisplayHostBinding): RecyclerView.ViewHolder(binding.root)

	override fun onCreateViewHolder(parent: ViewGroup, viewType: Int)
		= ViewHolder(ItemDisplayHostBinding.inflate(LayoutInflater.from(parent.context), parent, false))

	override fun getItemCount() = hosts.count()

	override fun onBindViewHolder(holder: ViewHolder, position: Int)
	{
		val context = holder.itemView.context
		val host = hosts[position]
		holder.binding.also {
			it.nameTextView.text = host.name ?: host.host
			it.hostTextView.text = host.host
			it.badgeTextView.setText(when
			{
				host.isRegistered -> R.string.at_badge_registered
				host is ManualDisplayHost -> R.string.at_badge_manual
				else -> R.string.at_badge_unregistered
			})
			it.bottomInfoTextView.text = (host as? DiscoveredDisplayHost)?.discoveredHost?.let { discoveredHost ->
				val app = discoveredHost.runningAppName ?: discoveredHost.runningAppTitleid
				if(app != null) "🎮  $app" else ""
			} ?: ""
			val state = (host as? DiscoveredDisplayHost)?.discoveredHost?.state
			val (stateText, stateColor) = when(state)
			{
				DiscoveryHost.State.READY -> R.string.at_state_ready to R.color.at_green
				DiscoveryHost.State.STANDBY -> R.string.at_state_standby to R.color.at_amber
				else -> R.string.at_state_unknown to R.color.at_text_secondary
			}
			val color = ContextCompat.getColor(context, stateColor)
			it.stateTextView.setText(stateText)
			it.stateTextView.setTextColor(color)
			it.stateDot.setColorFilter(color)
			it.stateIndicatorImageView.setImageResource(
				when(state)
				{
					DiscoveryHost.State.STANDBY -> if(host.isPS5) R.drawable.ic_console_ps5_standby else R.drawable.ic_console_standby
					DiscoveryHost.State.READY -> if(host.isPS5) R.drawable.ic_console_ps5_ready else R.drawable.ic_console_ready
					else -> if(host.isPS5) R.drawable.ic_console_ps5 else R.drawable.ic_console
				}
			)
			it.root.contentDescription = "${it.nameTextView.text}, ${context.getString(stateText)}"
			it.root.setOnClickListener { clickCallback(host) }
			// holding OK on a TV remote
			it.root.setOnLongClickListener { longClickCallback(host); true }
		}
	}
}
