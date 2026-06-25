package com.kvms.tv.ui.download

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.kvms.tv.R
import com.kvms.tv.download.DownloadItem
import java.io.File

class DownloadAdapter(
    private val onClick: (DownloadItem) -> Unit
) : ListAdapter<DownloadItem, DownloadAdapter.VH>(DIFF) {

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<DownloadItem>() {
            override fun areItemsTheSame(a: DownloadItem, b: DownloadItem) = a.id == b.id
            override fun areContentsTheSame(a: DownloadItem, b: DownloadItem) = a == b
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.title)
        val status: TextView = view.findViewById(R.id.status)
        val progress: ProgressBar = view.findViewById(R.id.progress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false)
        view.setOnFocusChangeListener { v, hasFocus ->
            v.scaleX = if (hasFocus) 1.03f else 1f
            v.scaleY = if (hasFocus) 1.03f else 1f
            v.elevation = if (hasFocus) 12f else 0f
        }
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.title.text = item.displayName
        holder.status.text = statusText(item)
        holder.progress.progress = item.progress
        holder.itemView.setOnClickListener { onClick(item) }
    }

    private fun statusText(item: DownloadItem): String {
        return when (item.status) {
            DownloadItem.STATUS_COMPLETED -> {
                val sizeMb = File(item.filePath).length() / 1024f / 1024f
                "已完成  ${"%.1f".format(sizeMb)} MB"
            }
            DownloadItem.STATUS_DOWNLOADING -> {
                "下载中  ${item.downloadedSegments}/${item.totalSegments.coerceAtLeast(1)}  ${item.progress}%"
            }
            DownloadItem.STATUS_FAILED -> "失败  ${item.error.ifEmpty { "点击重试" }}"
            else -> "等待下载"
        }
    }
}
