package com.metrolist.android.local

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.InputStream

object PublicMusicExporter {
    private const val TAG = "PublicMusicExporter"
    private const val SUBDIRECTORY = "Metrolist"
    private val PUBLIC_RELATIVE_PATH = "${Environment.DIRECTORY_MUSIC}/$SUBDIRECTORY"

    suspend fun exportDownloadedSong(
        context: Context,
        song: SongItem,
        resource: PlaybackResource?,
        openFallbackStream: (() -> InputStream?)? = null,
    ): Uri? =
        withContext(Dispatchers.IO) {
            if (song.isLocal || LocalMediaScanner.isLocalSongId(song.id)) return@withContext null

            val artistName =
                song.artists
                    .joinToString(", ") { it.displayName }
                    .trim()
                    .takeIf { it.isNotEmpty() }

            val (extension, mimeType) = resolveAudioFormat(resource?.mimeType)
            val fileName = buildSafeFileName(artistName, song.title, extension)

            if (alreadyExistsInPublicMusic(context, fileName)) {
                return@withContext null
            }

            val sourceOpener: () -> InputStream? = {
                openLocalResourceStream(context, resource) ?: openFallbackStream?.invoke()
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exportViaMediaStore(context, song, artistName, fileName, mimeType, sourceOpener)
                } else {
                    exportLegacyStorage(context, fileName, mimeType, sourceOpener)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Failed to export songId=%s to %s", song.id, PUBLIC_RELATIVE_PATH)
                null
            }
        }

    private fun openLocalResourceStream(
        context: Context,
        resource: PlaybackResource?,
    ): InputStream? {
        val rawUrl = resource?.url?.takeIf { it.isNotBlank() } ?: return null
        val uri = rawUrl.toUri()
        return when (uri.scheme) {
            "file" -> uri.path?.let(::File)?.takeIf { it.isFile }?.inputStream()
            "content" -> context.contentResolver.openInputStream(uri)
            null -> File(rawUrl).takeIf { it.isFile }?.inputStream()
            else -> null
        }
    }

    private fun alreadyExistsInPublicMusic(
        context: Context,
        fileName: String,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(MediaStore.Audio.Media._ID)
            val selection =
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND " +
                    "(${MediaStore.Audio.Media.RELATIVE_PATH} = ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} = ?)"
            val selectionArgs = arrayOf(fileName, PUBLIC_RELATIVE_PATH, "$PUBLIC_RELATIVE_PATH/")

            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) return true
            }
            return false
        }

        @Suppress("DEPRECATION")
        val targetDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), SUBDIRECTORY)
        return File(targetDir, fileName).exists()
    }

    private fun exportViaMediaStore(
        context: Context,
        song: SongItem,
        artistName: String?,
        fileName: String,
        mimeType: String,
        openSource: () -> InputStream?,
    ): Uri? {
        val input = openSource() ?: run {
            Timber.tag(TAG).d("No local audio stream available for export songId=%s", song.id)
            return null
        }

        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.TITLE, song.title)
                if (artistName != null) {
                    put(MediaStore.Audio.Media.ARTIST, artistName)
                }
                song.album?.name?.takeIf { it.isNotBlank() }?.let {
                    put(MediaStore.Audio.Media.ALBUM, it)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, PUBLIC_RELATIVE_PATH)
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }

        val destinationUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            input.use { src ->
                val out = resolver.openOutputStream(destinationUri)
                    ?: error("Unable to open MediaStore output stream")
                out.use { dst -> src.copyTo(dst) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publishValues = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                resolver.update(destinationUri, publishValues, null, null)
            }
            return destinationUri
        } catch (e: Throwable) {
            runCatching { resolver.delete(destinationUri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun exportLegacyStorage(
        context: Context,
        fileName: String,
        mimeType: String,
        openSource: () -> InputStream?,
    ): Uri? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val input = openSource() ?: return null
        val targetDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), SUBDIRECTORY)
        if (!targetDir.exists() && !targetDir.mkdirs()) return null
        val targetFile = File(targetDir, fileName)
        try {
            input.use { src ->
                targetFile.outputStream().use { dst -> src.copyTo(dst) }
            }
            MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
            return Uri.fromFile(targetFile)
        } catch (e: Throwable) {
            runCatching { targetFile.delete() }
            throw e
        }
    }

    private fun resolveAudioFormat(rawMimeType: String?): Pair<String, String> {
        val baseMime = rawMimeType?.substringBefore(';')?.trim()?.lowercase()
        return when (baseMime) {
            "audio/mp4", "audio/m4a", "audio/aac", "audio/x-m4a" -> "m4a" to "audio/mp4"
            "audio/webm", "video/webm" -> "webm" to "audio/webm"
            "audio/ogg", "application/ogg", "audio/opus" -> "ogg" to "audio/ogg"
            "audio/mpeg", "audio/mp3" -> "mp3" to "audio/mpeg"
            "audio/flac" -> "flac" to "audio/flac"
            "audio/wav", "audio/x-wav" -> "wav" to "audio/wav"
            else -> "m4a" to "audio/mp4"
        }
    }

    private fun buildSafeFileName(
        artistName: String?,
        title: String,
        extension: String,
    ): String {
        val rawBase = if (artistName != null) "$artistName - $title" else title
        val sanitized =
            rawBase
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '.')
                .take(120)
                .ifEmpty { "Metrolist_Track" }
        return "$sanitized.$extension"
    }
}
