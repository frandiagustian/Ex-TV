package com.extv.player.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.extv.player.R
import com.extv.player.model.Channel

class QuickChannelAdapter(
    private val onSelect: (Int) -> Unit
) : RecyclerView.Adapter<QuickChannelAdapter.VH>() {

    private var items: List<Channel> = emptyList()

    fun submitList(channels: List<Channel>) {
        items = channels
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_player_channel, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        holder.tvNumber.text = String.format("%02d", ch.number)
        holder.tvName.text = ch.name
        holder.itemView.setOnClickListener { onSelect(position) }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvNumber: TextView = view.findViewById(R.id.tvQuickNumber)
        val tvName: TextView = view.findViewById(R.id.tvQuickName)
    }
}
