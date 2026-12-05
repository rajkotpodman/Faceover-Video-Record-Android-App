package com.example.continuousrecorder.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.text.format.Formatter
import android.util.Size
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.continuousrecorder.databinding.ItemRecordedVideoBinding
import com.example.continuousrecorder.storage.RecordedVideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordedVideosAdapter(
    private val scope: CoroutineScope,
    private val onPlay: (RecordedVideoItem) -> Unit,
    private val onShare: (RecordedVideoItem) -> Unit,
    private val onDelete: (RecordedVideoItem) -> Unit
) : ListAdapter<RecordedVideoItem, RecordedVideosAdapter.VideoViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val binding = ItemRecordedVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VideoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VideoViewHolder(
        private val binding: ItemRecordedVideoBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var thumbnailJob: Job? = null

        fun bind(item: RecordedVideoItem) {
            val context = binding.root.context
            binding.videoNameText.text = item.name

            val dateText = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault())
                .format(Date(item.dateModifiedMillis))
            binding.videoDateText.text = dateText

            val sizeText = Formatter.formatShortFileSize(context, item.sizeBytes)
            val durationText = formatDurationMs(item.durationMs)
            binding.videoStatsText.text = "$durationText  ·  $sizeText"

            loadThumbnail(context, item)

            binding.root.setOnClickListener { onPlay(item) }
            binding.playButton.setOnClickListener { onPlay(item) }
            binding.shareButton.setOnClickListener { onShare(item) }
            binding.deleteButton.setOnClickListener { onDelete(item) }
        }

        private fun loadThumbnail(context: Context, item: RecordedVideoItem) {
            thumbnailJob?.cancel()
            binding.videoThumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
            binding.videoThumbnail.setImageResource(android.R.drawable.presence_video_online)

            thumbnailJob = scope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    fetchVideoThumbnail(context, item)
                }
                if (bitmap != null) {
                    binding.videoThumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
                    binding.videoThumbnail.setImageBitmap(bitmap)
                }
            }
        }

        private fun fetchVideoThumbnail(context: Context, item: RecordedVideoItem): Bitmap? {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(item.uri, Size(240, 240), null)
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, item.uri)
                        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun formatDurationMs(durationMs: Long): String {
            if (durationMs <= 0L) return "00:00"
            val totalSeconds = durationMs / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            return String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<RecordedVideoItem>() {
        override fun areItemsTheSame(oldItem: RecordedVideoItem, newItem: RecordedVideoItem) =
            oldItem.uri == newItem.uri

        override fun areContentsTheSame(oldItem: RecordedVideoItem, newItem: RecordedVideoItem) =
            oldItem == newItem
    }
}
