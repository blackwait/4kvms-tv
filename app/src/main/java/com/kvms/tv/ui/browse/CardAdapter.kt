package com.kvms.tv.ui.browse

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.kvms.tv.R
import com.kvms.tv.model.CardItem

class CardAdapter(private val onClick: (CardItem) -> Unit) :
    ListAdapter<CardItem, CardAdapter.VH>(DIFF) {

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<CardItem>() {
            override fun areItemsTheSame(a: CardItem, b: CardItem) = a.id == b.id
            override fun areContentsTheSame(a: CardItem, b: CardItem) = a == b
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById(R.id.cover)
        val title: TextView = view.findViewById(R.id.title)
        val status: TextView = view.findViewById(R.id.status)
        val badge: TextView = view.findViewById(R.id.badge)
        val rating: TextView = view.findViewById(R.id.rating)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_card, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setOnFocusChangeListener { v, hasFocus ->
            v.scaleX = if (hasFocus) 1.1f else 1f
            v.scaleY = if (hasFocus) 1.1f else 1f
            v.elevation = if (hasFocus) 16f else 0f
        }
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.title.text = item.title
        holder.status.text = item.status
        holder.badge.visibility = if (item.badge.isNotEmpty()) View.VISIBLE else View.GONE
        holder.badge.text = item.badge
        holder.rating.visibility = if (item.rating.isNotEmpty()) View.VISIBLE else View.GONE
        holder.rating.text = "★ ${item.rating}"
        Glide.with(holder.itemView.context).load(item.cover)
            .placeholder(R.color.bg_card).error(R.color.bg_card).into(holder.cover)
        holder.itemView.setOnClickListener { onClick(item) }
    }
}
