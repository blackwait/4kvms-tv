package com.kvms.tv.ui.download

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.kvms.tv.R
import com.kvms.tv.download.VideoGroup

class DownloadVideoAdapter(
    private val onClick: (VideoGroup) -> Unit,
    private val onDelete: (VideoGroup) -> Unit
) : ListAdapter<VideoGroup, DownloadVideoAdapter.VH>(DIFF) {

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<VideoGroup>() {
            override fun areItemsTheSame(a: VideoGroup, b: VideoGroup) = a.playId == b.playId
            override fun areContentsTheSame(a: VideoGroup, b: VideoGroup): Boolean {
                return a.title == b.title &&
                        a.completedCount == b.completedCount &&
                        a.totalCount == b.totalCount &&
                        a.totalSizeBytes == b.totalSizeBytes
            }
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById(R.id.cover)
        val title: TextView = view.findViewById(R.id.title)
        val info: TextView = view.findViewById(R.id.info)
        val deleteBtn: Button = view.findViewById(R.id.deleteBtn)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_download_video, parent, false)
        view.setOnFocusChangeListener { v, hasFocus ->
            v.scaleX = if (hasFocus) 1.03f else 1f
            v.scaleY = if (hasFocus) 1.03f else 1f
            v.elevation = if (hasFocus) 12f else 0f
        }
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val group = getItem(position)
        holder.title.text = group.title
        holder.info.text = "${group.completedCount}/${group.totalCount} 集  ${group.totalSizeMB} MB"
        Glide.with(holder.cover).load(group.cover).into(holder.cover)
        holder.itemView.setOnClickListener { onClick(group) }
        holder.deleteBtn.setOnClickListener { onDelete(group) }
    }
}
