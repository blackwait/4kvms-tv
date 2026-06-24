package com.kvms.tv.ui.history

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
import com.kvms.tv.history.WatchHistory

class HistoryAdapter(private val onClick: (WatchHistory) -> Unit) :
    ListAdapter<WatchHistory, HistoryAdapter.VH>(DIFF) {

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<WatchHistory>() {
            override fun areItemsTheSame(a: WatchHistory, b: WatchHistory) = a.playId == b.playId
            override fun areContentsTheSame(a: WatchHistory, b: WatchHistory) = a == b
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById(R.id.cover)
        val title: TextView = view.findViewById(R.id.title)
        val episode: TextView = view.findViewById(R.id.episode)
        val progress: TextView = view.findViewById(R.id.progress)
        val updated: TextView = view.findViewById(R.id.updated)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setOnFocusChangeListener { v, hasFocus ->
            v.scaleX = if (hasFocus) 1.04f else 1f
            v.scaleY = if (hasFocus) 1.04f else 1f
            v.elevation = if (hasFocus) 12f else 0f
        }
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.title.text = item.title
        holder.episode.text = "上次看到第${item.episodeNumber}集"
        holder.progress.text = buildProgressText(item.positionMs, item.durationMs)
        holder.updated.text = buildUpdatedText(item.updatedAt)
        Glide.with(holder.itemView.context)
            .load(item.cover)
            .placeholder(R.color.bg_card)
            .error(R.color.bg_card)
            .into(holder.cover)
        holder.itemView.setOnClickListener { onClick(item) }
    }

    private fun buildProgressText(positionMs: Long, durationMs: Long): String {
        val position = formatPosition(positionMs)
        if (durationMs <= 0L) return "进度 $position"
        val percent = ((positionMs * 100) / durationMs).coerceIn(0L, 100L)
        return "进度 $position / ${formatPosition(durationMs)}  $percent%"
    }

    private fun formatPosition(positionMs: Long): String {
        val totalSeconds = (positionMs / 1000).coerceAtLeast(0L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    private fun buildUpdatedText(updatedAt: Long): String {
        if (updatedAt <= 0L) return ""
        val deltaMinutes = ((System.currentTimeMillis() - updatedAt) / 60_000L).coerceAtLeast(0L)
        return when {
            deltaMinutes < 1 -> "刚刚看过"
            deltaMinutes < 60 -> "${deltaMinutes}分钟前"
            deltaMinutes < 24 * 60 -> "${deltaMinutes / 60}小时前"
            else -> "${deltaMinutes / (24 * 60)}天前"
        }
    }
}
