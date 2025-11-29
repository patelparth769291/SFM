package com.sfm.smartfilemanager

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.sfm.smartfilemanager.models.UploadItem
import com.sfm.smartfilemanager.models.UploadStatus

class UploadAdapter(
    private val onPlayClick: (UploadItem) -> Unit,
    private val onPauseClick: (UploadItem) -> Unit,
    private val onRetryClick: (UploadItem) -> Unit,
    private val onCancelClick: (UploadItem) -> Unit
) : ListAdapter<UploadItem, UploadAdapter.UploadViewHolder>(UploadDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UploadViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_upload, parent, false)
        return UploadViewHolder(view)
    }

    override fun onBindViewHolder(holder: UploadViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class UploadViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val textFileName: TextView = itemView.findViewById(R.id.textFileName)
        private val textFileSize: TextView = itemView.findViewById(R.id.textFileSize)
        private val textStatus: TextView = itemView.findViewById(R.id.textStatus)
        private val progressBar: ProgressBar = itemView.findViewById(R.id.progressBar)
        private val textProgress: TextView = itemView.findViewById(R.id.textProgress)
        private val buttonPlay: MaterialButton = itemView.findViewById(R.id.buttonPlay)
        private val buttonPause: MaterialButton = itemView.findViewById(R.id.buttonPause)
        private val buttonCancel: MaterialButton = itemView.findViewById(R.id.buttonCancel)
        private val buttonRetry: MaterialButton = itemView.findViewById(R.id.buttonRetry)

        fun bind(item: UploadItem) {
            textFileName.text = item.fileName
            textFileSize.text = formatFileSize(item.fileSize)
            textStatus.text = item.uploadSpeed
            progressBar.progress = item.progress
            textProgress.text = "${item.progress}%"

            when (item.status) {
                UploadStatus.PENDING -> {
                    buttonPlay.visibility = View.VISIBLE
                    buttonPause.visibility = View.GONE
                    buttonRetry.visibility = View.GONE
                    buttonCancel.visibility = View.VISIBLE
                    progressBar.progress = 0
                    textProgress.text = "0%"
                }
                UploadStatus.UPLOADING -> {
                    buttonPlay.visibility = View.GONE
                    buttonPause.visibility = View.VISIBLE
                    buttonRetry.visibility = View.GONE
                    buttonCancel.visibility = View.VISIBLE
                    progressBar.progress = minOf(item.progress, 99)  // Max 99% while uploading
                    textProgress.text = "${minOf(item.progress, 99)}%"
                }
                UploadStatus.PAUSED -> {
                    buttonPlay.visibility = View.VISIBLE
                    buttonPause.visibility = View.GONE
                    buttonRetry.visibility = View.GONE
                    buttonCancel.visibility = View.VISIBLE
                }
                UploadStatus.COMPLETED -> {
                    buttonPlay.visibility = View.GONE
                    buttonPause.visibility = View.GONE
                    buttonRetry.visibility = View.GONE
                    buttonCancel.visibility = View.GONE
                    textStatus.text = "✅ Completed"
                    progressBar.progress = 100  // Show 100% for completed
                    textProgress.text = "100%"
                }
                UploadStatus.FAILED -> {
                    buttonPlay.visibility = View.GONE
                    buttonPause.visibility = View.GONE
                    buttonRetry.visibility = View.VISIBLE
                    buttonCancel.visibility = View.VISIBLE
                    textStatus.text = "❌ Failed"
                }
            }

            buttonPlay.setOnClickListener { onPlayClick(item) }
            buttonPause.setOnClickListener { onPauseClick(item) }
            buttonRetry.setOnClickListener { onRetryClick(item) }
            buttonCancel.setOnClickListener { onCancelClick(item) }
        }

        private fun formatFileSize(bytes: Long): String {
            return when {
                bytes < 1024 -> "$bytes B"
                bytes < 1024 * 1024 -> "${bytes / 1024} KB"
                bytes < 1024 * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
                else -> "${bytes / (1024 * 1024 * 1024)} GB"
            }
        }
    }

    class UploadDiffCallback : DiffUtil.ItemCallback<UploadItem>() {
        override fun areItemsTheSame(oldItem: UploadItem, newItem: UploadItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: UploadItem, newItem: UploadItem): Boolean {
            return oldItem == newItem
        }
    }
}