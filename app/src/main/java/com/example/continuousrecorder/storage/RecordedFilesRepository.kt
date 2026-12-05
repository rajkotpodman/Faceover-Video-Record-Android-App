package com.example.continuousrecorder.storage

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Represents a saved video segment in `Movies/ContinuousRecorder/`.
 */
data class RecordedVideoItem(
    val id: Long,
    val name: String,
    val uri: Uri,
    val sizeBytes: Long,
    val dateModifiedMillis: Long,
    val durationMs: Long,
    val filePath: String? = null
)

/**
 * Queries and deletes recorded video segments across MediaStore (API 29+)
 * and legacy external storage (API <= 28).
 */
object RecordedFilesRepository {

    suspend fun loadRecordedVideos(context: Context): List<RecordedVideoItem> =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                loadFromMediaStore(context)
            } else {
                loadFromLegacyFolder(context)
            }
        }

    suspend fun deleteVideo(context: Context, item: RecordedVideoItem): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.delete(item.uri, null, null) > 0
                } else {
                    val path = item.filePath ?: return@withContext false
                    File(path).delete()
                }
            } catch (_: Exception) {
                false
            }
        }

    private fun loadFromMediaStore(context: Context): List<RecordedVideoItem> {
        val result = mutableListOf<RecordedVideoItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION
        )

        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND " +
            "${MediaStore.Video.Media.IS_PENDING} = 0"
        val selectionArgs = arrayOf("%${VideoSegmentManager.APP_FOLDER_NAME}%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "video_$id.mp4"
                val size = cursor.getLong(sizeCol)
                val dateAddedSec = cursor.getLong(dateCol)
                val durationMs = cursor.getLong(durationCol)
                val contentUri = ContentUris.withAppendedId(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    id
                )

                result.add(
                    RecordedVideoItem(
                        id = id,
                        name = name,
                        uri = contentUri,
                        sizeBytes = size,
                        dateModifiedMillis = dateAddedSec * 1000L,
                        durationMs = durationMs
                    )
                )
            }
        }
        return result
    }

    private fun loadFromLegacyFolder(context: Context): List<RecordedVideoItem> {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            VideoSegmentManager.APP_FOLDER_NAME
        )
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        val files = dir.listFiles { file ->
            file.isFile && file.extension.equals("mp4", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() } ?: return emptyList()

        return files.mapIndexed { index, file ->
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val durationMs = readDurationSafely(file.absolutePath)
            RecordedVideoItem(
                id = index.toLong(),
                name = file.name,
                uri = uri,
                sizeBytes = file.length(),
                dateModifiedMillis = file.lastModified(),
                durationMs = durationMs,
                filePath = file.absolutePath
            )
        }
    }

    private fun readDurationSafely(path: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}
