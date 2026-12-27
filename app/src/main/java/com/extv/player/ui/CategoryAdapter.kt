package com.extv.player.ui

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
            selectedCategory = category
            notifyDataSetChanged()
            onSelect(category)
        }
        holder.tv.setOnFocusChangeListener { v, hasFocus ->
            v.animate().scaleX(if (hasFocus) 1.06f else 1.0f)
                .scaleY(if (hasFocus) 1.06f else 1.0f)
                .setDuration(120)
                .start()
        }
    }

    override fun getItemCount(): Int = categories.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}
