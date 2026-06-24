package com.kvms.tv.ui.detail

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.model.Episode

class EpisodeAdapter(
    private val episodes: List<Episode>,
    private val currentEpisodeNumber: Int?,
    private val onClick: (Episode) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.VH>() {

    class VH(val btn: Button) : RecyclerView.ViewHolder(btn)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val btn = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false) as Button
        btn.isFocusable = true
        btn.isFocusableInTouchMode = true
        btn.setOnFocusChangeListener { v, hasFocus ->
            v.scaleX = if (hasFocus) 1.15f else 1f
            v.scaleY = if (hasFocus) 1.15f else 1f
            v.elevation = if (hasFocus) 8f else 0f
        }
        return VH(btn)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ep = episodes[position]
        val isCurrent = ep.n == currentEpisodeNumber
        holder.btn.isSelected = isCurrent
        holder.btn.text = if (isCurrent) "✓${ep.n}" else ep.n.toString()
        holder.btn.setOnClickListener { onClick(ep) }
    }

    override fun getItemCount() = episodes.size
}
