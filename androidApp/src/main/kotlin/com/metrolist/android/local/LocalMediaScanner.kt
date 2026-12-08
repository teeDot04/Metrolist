package com.metrolist.android.local

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.SongEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

object LocalMediaScanner {
    const val LOCAL_ID_PREFIX = "local_"

    private val ALBUM_ART_URI: Uri = "content://media/external/audio/albumart".toUri()

    data class ScanResult(
        val totalFound: Int,
        val addedOrUpdated: Int,
        val removedFromLibrary: Int,
    )

    fun isLocalSongId(songId: String?): Boolean =
        songId?.startsWith(LOCAL_ID_PREFIX) == true

    fun resolvePlaybackUri(songId: String): Uri? {
        if (!songId.startsWith(LOCAL_ID_PREFIX)) return null
        val mediaStoreId = songId.removePrefix(LOCAL_ID_PREFIX).toLongOrNull() ?: return null
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaStoreId)
    }

    suspend fun scanAndSave(
        context: Context,
        database: MusicDatabase,
    ): ScanResult =
        withContext(Dispatchers.IO) {
            val scannedTracks = queryDeviceAudio(context)
            val dao = database.dao()
            val existingById = dao.getLocalSongEntities().associateBy { it.id }
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

            val scannedIds = HashSet<String>(scannedTracks.size)
            val toUpsert = ArrayList<SongEntity>(scannedTracks.size)
            var addedOrUpdated = 0

            for (track in scannedTracks) {
                scannedIds += track.songId
                val existing = existingById[track.songId]
                val entity =
                    SongEntity(
                        id = track.songId,
                        title = track.title,
                        customTitle = existing?.customTitle,
                        customArtist = existing?.customArtist ?: track.artistName,
                        duration = track.durationSeconds,
                        thumbnailUrl = existing?.thumbnailUrl ?: track.albumArtUri,
                        albumId = existing?.albumId,
                        albumName = track.albumName ?: existing?.albumName,
                        explicit = existing?.explicit ?: false,
                        year = existing?.year,
                        date = existing?.date,
                        dateModified = existing?.dateModified,
                        liked = existing?.liked ?: false,
                        likedDate = existing?.likedDate,
                        totalPlayTime = existing?.totalPlayTime ?: 0L,
                        inLibrary = existing?.inLibrary ?: now,
                        dateDownload = existing?.dateDownload,
                        isLocal = true,
                        libraryAddToken = existing?.libraryAddToken,
                        libraryRemoveToken = existing?.libraryRemoveToken,
                        lyricsOffset = existing?.lyricsOffset ?: 0,
                        romanizeLyrics = existing?.romanizeLyrics ?: true,
                        isDownloaded = existing?.isDownloaded ?: false,
                        isUploaded = existing?.isUploaded ?: false,
                        isVideo = false,
                        isEpisode = false,
                        playbackPosition = existing?.playbackPosition,
                        uploadEntityId = existing?.uploadEntityId,
                        isCached = false,
                        explicitness = existing?.explicitness,
                        isUnavailable = false,
                    )
                if (existing == null || existing != entity) {
                    toUpsert += entity
                    addedOrUpdated++
                }
            }

            var removedCount = 0
            for (existing in existingById.values) {
                if (existing.id !in scannedIds && existing.inLibrary != null) {
                    toUpsert += existing.copy(inLibrary = null, isUnavailable = true)
                    removedCount++
                }
            }

            if (toUpsert.isNotEmpty()) {
                dao.upsertSongEntities(toUpsert)
            }

            ScanResult(
                totalFound = scannedTracks.size,
                addedOrUpdated = addedOrUpdated,
                removedFromLibrary = removedCount,
            )
        }

    private fun queryDeviceAudio(context: Context): List<ScannedTrack> {
        val tracks = mutableListOf<ScannedTrack>()
        val projection =
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
            )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val mediaId = cursor.getLong(idCol)
                val rawTitle = cursor.getString(titleCol)?.trim()
                val rawArtist = cursor.getString(artistCol)?.trim()
                val rawAlbum = cursor.getString(albumCol)?.trim()
                val albumId = cursor.getLong(albumIdCol)
                val durationMs = cursor.getLong(durationCol)

                tracks +=
                    ScannedTrack(
                        songId = "$LOCAL_ID_PREFIX$mediaId",
                        title = rawTitle?.takeIf { it.isNotEmpty() } ?: "Track $mediaId",
                        artistName =
                            rawArtist?.takeIf {
                                it.isNotEmpty() && !it.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true)
                            },
                        albumName =
                            rawAlbum?.takeIf {
                                it.isNotEmpty() && !it.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true)
                            },
                        albumArtUri =
                            albumId.takeIf { it > 0L }?.let {
                                ContentUris.withAppendedId(ALBUM_ART_URI, it).toString()
                            },
                        durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(1),
                    )
            }
        }
        return tracks
    }

    private data class ScannedTrack(
        val songId: String,
        val title: String,
        val artistName: String?,
        val albumName: String?,
        val albumArtUri: String?,
        val durationSeconds: Int,
    )
}
