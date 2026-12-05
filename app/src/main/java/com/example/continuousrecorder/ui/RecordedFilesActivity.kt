package com.example.continuousrecorder.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.continuousrecorder.R
import com.example.continuousrecorder.databinding.ActivityRecordedFilesBinding
import com.example.continuousrecorder.storage.RecordedFilesRepository
import com.example.continuousrecorder.storage.RecordedVideoItem
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Displays all saved video segments from `Movies/ContinuousRecorder/` with a summary header card,
 * asynchronous video thumbnails, and Play (`ACTION_VIEW`), Share (`ACTION_SEND`), and Delete actions.
 */
class RecordedFilesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordedFilesBinding
    private lateinit var adapter: RecordedVideosAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordedFilesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val baseToolbarTop = binding.toolbar.paddingTop
        val baseListBottom = binding.videosRecyclerView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.toolbar.updatePadding(top = baseToolbarTop + bars.top)
            binding.videosRecyclerView.updatePadding(bottom = baseListBottom + bars.bottom)
            insets
        }

        adapter = RecordedVideosAdapter(
            scope = lifecycleScope,
            onPlay = ::playVideo,
            onShare = ::shareVideo,
            onDelete = ::confirmDeleteVideo
        )
        binding.videosRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.videosRecyclerView.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshVideos()
    }

    private fun refreshVideos() {
        lifecycleScope.launch {
            val items = RecordedFilesRepository.loadRecordedVideos(this@RecordedFilesActivity)
            adapter.submitList(items)

            val totalBytes = items.sumOf { it.sizeBytes }
            val formattedTotal = Formatter.formatFileSize(
                this@RecordedFilesActivity,
                totalBytes
            )
            binding.recordingCountText.text = getString(
                R.string.recorded_files_count_format,
                items.size
            )
            binding.storageSummaryText.text = getString(
                R.string.recorded_files_storage_format,
                formattedTotal
            )
            binding.emptyStateContainer.visibility =
                if (items.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun playVideo(item: RecordedVideoItem) {
        val playIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(item.uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(playIntent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.error_no_video_player, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareVideo(item: RecordedVideoItem) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, item.uri)
            clipData = ClipData.newRawUri(item.name, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_video_title)))
    }

    private fun confirmDeleteVideo(item: RecordedVideoItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_video_title)
            .setMessage(getString(R.string.delete_video_message, item.name))
            .setPositiveButton(R.string.action_delete) { _, _ ->
                lifecycleScope.launch {
                    val deleted = RecordedFilesRepository.deleteVideo(
                        this@RecordedFilesActivity,
                        item
                    )
                    val toastRes = if (deleted) {
                        R.string.delete_video_success
                    } else {
                        R.string.delete_video_failed
                    }
                    Toast.makeText(this@RecordedFilesActivity, toastRes, Toast.LENGTH_SHORT).show()
                    refreshVideos()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
