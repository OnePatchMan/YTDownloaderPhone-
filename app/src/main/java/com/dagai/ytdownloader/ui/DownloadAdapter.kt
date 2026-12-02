package com.dagai.ytdownloader.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.dagai.ytdownloader.R
import com.dagai.ytdownloader.databinding.ItemDownloadBinding
import com.dagai.ytdownloader.model.DownloadItem
import com.dagai.ytdownloader.model.DownloadStatus
import com.dagai.ytdownloader.model.MediaFormat

class DownloadAdapter(
    private val onCancelClick: (DownloadItem) -> Unit,
    private val onOpenClick: (DownloadItem) -> Unit
) : ListAdapter<DownloadItem, DownloadAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDownloadBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemDownloadBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DownloadItem) {
            val ctx = binding.root.context

            binding.tvFormatBadge.text = item.format.label
            val formatColor = if (item.format == MediaFormat.MP3) {
                ContextCompat.getColor(ctx, R.color.accent_mp3)
            } else {
                ContextCompat.getColor(ctx, R.color.accent_mp4)
            }
            binding.tvFormatBadge.setTextColor(formatColor)
            binding.tvFormatBadge.backgroundTintList = ColorStateList.valueOf(
                (formatColor and 0x00FFFFFF) or 0x26000000
            )

            binding.tvQualityBadge.text = item.qualityLabel
            binding.tvTitle.text = item.title
            binding.tvStatus.text = item.errorMessage ?: item.statusDetail

            when (item.status) {
                DownloadStatus.QUEUED,
                DownloadStatus.PREPARING -> {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.isIndeterminate = true
                    binding.progressBar.setIndicatorColor(
                        ContextCompat.getColor(ctx, R.color.accent_primary)
                    )
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                    binding.btnItemAction.visibility = View.VISIBLE
                    binding.btnItemAction.text = ctx.getString(R.string.btn_cancel)
                    binding.btnItemAction.setOnClickListener { onCancelClick(item) }
                }

                DownloadStatus.DOWNLOADING -> {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.isIndeterminate = item.progress <= 0
                    binding.progressBar.progress = item.progress
                    binding.progressBar.setIndicatorColor(
                        ContextCompat.getColor(ctx, R.color.accent_primary)
                    )
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                    binding.btnItemAction.visibility = View.VISIBLE
                    binding.btnItemAction.text = ctx.getString(R.string.btn_cancel)
                    binding.btnItemAction.setOnClickListener { onCancelClick(item) }
                }

                DownloadStatus.PROCESSING -> {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.isIndeterminate = true
                    binding.progressBar.setIndicatorColor(
                        ContextCompat.getColor(ctx, R.color.accent_warning)
                    )
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.accent_warning))
                    binding.btnItemAction.visibility = View.VISIBLE
                    binding.btnItemAction.text = ctx.getString(R.string.btn_cancel)
                    binding.btnItemAction.setOnClickListener { onCancelClick(item) }
                }

                DownloadStatus.COMPLETED -> {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.isIndeterminate = false
                    binding.progressBar.progress = 100
                    binding.progressBar.setIndicatorColor(
                        ContextCompat.getColor(ctx, R.color.accent_success)
                    )
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.accent_success))
                    binding.btnItemAction.visibility =
                        if (item.savedUri != null) View.VISIBLE else View.GONE
                    binding.btnItemAction.text = ctx.getString(R.string.btn_open)
                    binding.btnItemAction.setOnClickListener { onOpenClick(item) }
                }

                DownloadStatus.FAILED -> {
                    binding.progressBar.visibility = View.GONE
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.accent_error))
                    binding.btnItemAction.visibility = View.GONE
                }

                DownloadStatus.CANCELLED -> {
                    binding.progressBar.visibility = View.GONE
                    binding.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                    binding.btnItemAction.visibility = View.GONE
                }
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<DownloadItem>() {
        override fun areItemsTheSame(oldItem: DownloadItem, newItem: DownloadItem): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: DownloadItem, newItem: DownloadItem): Boolean =
            oldItem == newItem
    }
}
