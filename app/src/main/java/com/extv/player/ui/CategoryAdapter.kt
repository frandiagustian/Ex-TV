package com.extv.player.ui

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.extv.player.R

class CategoryAdapter(
    private val onSelect: (String) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.VH>() {

    private var categories: List<String> = emptyList()
    private var selectedCategory: String = "Semua"

    fun submitList(items: List<String>, selected: String) {
        categories = items
        selectedCategory = selected
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val tv = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category, parent, false) as TextView
        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val category = categories[position]
        holder.tv.text = category
        holder.tv.isSelected = category == selectedCategory
        holder.tv.setOnClickListener {
            val oldPos = categories.indexOf(selectedCategory)
            selectedCategory = category
            val newPos = holder.bindingAdapterPosition
            if (oldPos >= 0 && oldPos != newPos) {
                notifyItemChanged(oldPos)
            }
            if (newPos >= 0) {
                notifyItemChanged(newPos)
            }
            onSelect(category)
        }
        holder.tv.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                val pos = holder.bindingAdapterPosition
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos == 0) {
                    return@setOnKeyListener true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos == categories.size - 1) {
                    return@setOnKeyListener true
                }
            }
            false
        }
        holder.tv.setOnFocusChangeListener { v, hasFocus ->
            v.animate().scaleX(if (hasFocus) 1.03f else 1.0f)
                .scaleY(if (hasFocus) 1.03f else 1.0f)
                .setDuration(120)
                .start()
        }
    }

    override fun getItemCount(): Int = categories.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}
