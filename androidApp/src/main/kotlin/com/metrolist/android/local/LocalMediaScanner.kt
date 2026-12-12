package com.metrolist.android.local

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.edit
import androidx.core.net.toUri
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.AlbumEntity
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.db.entities.SongEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.io.File
import java.security.MessageDigest
import kotlin.time.Clock

object LocalMediaScanner {
    const val LOCAL_ID_PREFIX = "local_"
    private const val DOC_URI_PREFIX = "doc_"
    private const val LOCAL_ARTIST_PREFIX = "local_artist_"
    private const val LOCAL_ALBUM_PREFIX = "local_album_"
    private const val BATCH_SIZE = 20

    private val scannerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanLock = Any()
    private var activeScanJob: Job? = null

    private val ARTIST_PAREN_FEAT_REGEX =
        Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring)\s+([^\)\]]+)[\)\]]""", RegexOption.IGNORE_CASE)
    private val ARTIST_SPLIT_REGEX =
        Regex("""\s*(?:,|;|/|\||&|\bfeat\.?|\bft\.?|\bfeaturing\b)\s*""", RegexOption.IGNORE_CASE)

    data class ScanProgress(
        val isScanning: Boolean = false,
        val processed: Int = 0,
        val total: Int = 0,
        val eventId: Long = 0L,
        val message: String? = null,
        val isError: Boolean = false,
    )

    private val _scanProgress = MutableStateFlow(ScanProgress())
    val scanProgress: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

    private const val PREFS_NAME = "metrolist_local_media"
    private const val KEY_SAVED_FOLDER_URI = "saved_folder_uri"

    private val SUPPORTED_EXTENSIONS =
        setOf("mp3", "m4a", "opus", "ogg", "flac", "wav", "webm")

    private val SUPPORTED_MIME_TYPES =
        setOf(
            "audio/mpeg",
            "audio/mp3",
            "audio/mp4",
            "audio/x-m4a",
            "audio/m4a",
            "audio/aac",
            "audio/opus",
            "audio/ogg",
            "application/ogg",
            "audio/flac",
            "audio/x-flac",
            "audio/wav",
            "audio/x-wav",
            "audio/webm",
        )

    class FolderAccessException(
        message: String,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    data class ScanResult(
        val totalFound: Int,
        val addedOrUpdated: Int,
        val skippedFiles: Int,
        val removedFromLibrary: Int,
    )

    fun isLocalSongId(songId: String?): Boolean =
        songId?.startsWith(LOCAL_ID_PREFIX) == true

    fun resolvePlaybackUri(songId: String): Uri? {
        if (!songId.startsWith(LOCAL_ID_PREFIX)) return null
        val suffix = songId.removePrefix(LOCAL_ID_PREFIX)
        if (suffix.startsWith(DOC_URI_PREFIX)) {
            val encoded = suffix.removePrefix(DOC_URI_PREFIX)
            return runCatching {
                val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                String(bytes, Charsets.UTF_8).toUri()
            }.getOrNull()
        }
        val mediaStoreId = suffix.toLongOrNull() ?: return null
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaStoreId)
    }

    fun getSavedFolderUri(context: Context): Uri? =
        runCatching {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SAVED_FOLDER_URI, null)
                ?.takeIf { it.isNotBlank() }
                ?.toUri()
        }.getOrNull()

    fun saveFolderUri(
        context: Context,
        uri: Uri?,
    ) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                if (uri == null) remove(KEY_SAVED_FOLDER_URI) else putString(KEY_SAVED_FOLDER_URI, uri.toString())
            }
        }
    }

    fun hasPersistedTreePermission(
        context: Context,
        treeUri: Uri,
    ): Boolean =
        runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission
            }
        }.getOrDefault(false)

    fun getFolderDisplayName(
        context: Context,
        treeUri: Uri,
    ): String? =
        runCatching {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            } ?: treeDocId.substringAfterLast(':').substringAfterLast('/').takeIf { it.isNotBlank() }
        }.getOrNull()

    fun startFolderScan(
        context: Context,
        database: MusicDatabase,
        treeUri: Uri,
    ) {
        val appContext = context.applicationContext
        synchronized(scanLock) {
            if (activeScanJob?.isActive == true) return
            _scanProgress.update { current ->
                ScanProgress(
                    isScanning = true,
                    processed = 0,
                    total = 0,
                    eventId = current.eventId,
                    message = null,
                    isError = false,
                )
            }
            activeScanJob =
                scannerScope.launch {
                    try {
                        val result =
                            scanFolderAndSave(
                                context = appContext,
                                database = database,
                                treeUri = treeUri,
                                onProgress = { processed, total ->
                                    _scanProgress.update { current ->
                                        current.copy(
                                            isScanning = true,
                                            processed = processed,
                                            total = total,
                                        )
                                    }
                                },
                            )
                        val summary =
                            if (result.skippedFiles > 0) {
                                "Scanned ${result.totalFound} tracks (${result.addedOrUpdated} updated, ${result.skippedFiles} skipped)"
                            } else {
                                "Scanned ${result.totalFound} tracks (${result.addedOrUpdated} updated)"
                            }
                        _scanProgress.update { current ->
                            ScanProgress(
                                isScanning = false,
                                processed = result.totalFound,
                                total = result.totalFound,
                                eventId = current.eventId + 1L,
                                message = summary,
                                isError = false,
                            )
                        }
                    } catch (e: CancellationException) {
                        _scanProgress.update { current ->
                            current.copy(isScanning = false)
                        }
                        throw e
                    } catch (e: FolderAccessException) {
                        if (!hasPersistedTreePermission(appContext, treeUri)) {
                            saveFolderUri(appContext, null)
                        }
                        _scanProgress.update { current ->
                            ScanProgress(
                                isScanning = false,
                                processed = current.processed,
                                total = current.total,
                                eventId = current.eventId + 1L,
                                message = e.message ?: "Unable to access selected folder",
                                isError = true,
                            )
                        }
                    } catch (_: SecurityException) {
                        saveFolderUri(appContext, null)
                        _scanProgress.update { current ->
                            ScanProgress(
                                isScanning = false,
                                processed = current.processed,
                                total = current.total,
                                eventId = current.eventId + 1L,
                                message = "Folder permission was denied or revoked",
                                isError = true,
                            )
                        }
                    } catch (e: Exception) {
                        _scanProgress.update { current ->
                            ScanProgress(
                                isScanning = false,
                                processed = current.processed,
                                total = current.total,
                                eventId = current.eventId + 1L,
                                message = e.message?.takeIf { it.isNotBlank() } ?: "Failed to scan local music folder",
                                isError = true,
                            )
                        }
                    } finally {
                        synchronized(scanLock) {
                            activeScanJob = null
                        }
                    }
                }
        }
    }

    suspend fun scanFolderAndSave(
        context: Context,
        database: MusicDatabase,
        treeUri: Uri,
        onProgress: suspend (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): ScanResult =
        withContext(Dispatchers.IO) {
            if (!hasPersistedTreePermission(context, treeUri)) {
                throw FolderAccessException("Folder permission was revoked. Please select the folder again.")
            }

            val rootFolderName = getFolderDisplayName(context, treeUri) ?: "Local Music"
            val discoveredFiles = discoverAudioFiles(context, treeUri, rootFolderName)
            val total = discoveredFiles.size
            withContext(Dispatchers.Main) { onProgress(0, total) }

            val dao = database.dao()
            val existingLocals = dao.getLocalSongEntities()
            val existingSongsById = existingLocals.associateBy { it.id }
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

            val scannedIds = HashSet<String>(total)
            val albumAccumulators = HashMap<String, AlbumAccumulator>()
            var addedOrUpdated = 0
            var skippedFiles = 0
            var processed = 0

            for (chunk in discoveredFiles.chunked(BATCH_SIZE)) {
                currentCoroutineContext().ensureActive()

                val extractedTracks = ArrayList<ExtractedTrack>(chunk.size)
                for (file in chunk) {
                    currentCoroutineContext().ensureActive()
                    val extracted = extractTrackMetadata(context, file)
                    if (extracted == null) {
                        skippedFiles++
                    } else {
                        extractedTracks += extracted
                        scannedIds += extracted.songId
                    }
                }

                if (extractedTracks.isNotEmpty()) {
                    val artistIds = extractedTracks.flatMap { track -> track.artists.map { it.id } }.distinct()
                    val albumIds = extractedTracks.map { it.albumId }.distinct()
                    val existingArtists =
                        artistIds
                            .chunked(BATCH_SIZE)
                            .flatMap { dao.artistEntitiesByIds(it) }
                            .associateBy { it.id }
                    val existingAlbums = dao.albumEntitiesByIds(albumIds).associateBy { it.id }

                    val batchArtists = LinkedHashMap<String, ArtistEntity>()
                    val batchAlbums = LinkedHashMap<String, AlbumEntity>()
                    val batchSongs = ArrayList<SongEntity>(extractedTracks.size)
                    val batchSongArtists = ArrayList<SongArtistMap>(extractedTracks.size * 2)

                    for (track in extractedTracks) {
                        for (artist in track.artists) {
                            val existingArtist = existingArtists[artist.id]
                            if (artist.id !in batchArtists) {
                                batchArtists[artist.id] =
                                    ArtistEntity(
                                        id = artist.id,
                                        name = artist.name,
                                        thumbnailUrl = existingArtist?.thumbnailUrl ?: track.thumbnailUrl,
                                        channelId = existingArtist?.channelId,
                                        lastUpdateTime = now,
                                        bookmarkedAt = existingArtist?.bookmarkedAt,
                                        isLocal = true,
                                        isPodcastChannel = false,
                                        description = existingArtist?.description,
                                    )
                            }
                        }

                        val acc =
                            albumAccumulators.getOrPut(track.albumId) {
                                AlbumAccumulator(
                                    title = track.albumName,
                                    year = track.year,
                                    thumbnailUrl = track.thumbnailUrl,
                                )
                            }
                        acc.songCount += 1
                        acc.durationSec += track.durationSeconds.coerceAtLeast(0)
                        if (acc.year == null) acc.year = track.year
                        if (acc.thumbnailUrl == null) acc.thumbnailUrl = track.thumbnailUrl

                        val existingAlbum = existingAlbums[track.albumId]
                        batchAlbums[track.albumId] =
                            AlbumEntity(
                                id = track.albumId,
                                playlistId = existingAlbum?.playlistId,
                                title = acc.title,
                                year = existingAlbum?.year ?: acc.year,
                                thumbnailUrl = existingAlbum?.thumbnailUrl ?: acc.thumbnailUrl,
                                themeColor = existingAlbum?.themeColor,
                                songCount = acc.songCount,
                                duration = acc.durationSec,
                                explicit = existingAlbum?.explicit ?: false,
                                lastUpdateTime = now,
                                bookmarkedAt = existingAlbum?.bookmarkedAt,
                                likedDate = existingAlbum?.likedDate,
                                inLibrary = if (existingAlbum?.bookmarkedAt != null) existingAlbum.inLibrary else null,
                                isLocal = true,
                                isUploaded = false,
                                description = existingAlbum?.description,
                                otherVersions = existingAlbum?.otherVersions,
                                tracksComplete = true,
                            )

                        val existingSong = existingSongsById[track.songId]
                        val preservedCustomArtist =
                            existingSong?.customArtist?.takeUnless { existing ->
                                existing == track.rawArtist ||
                                    existing == track.displayArtist ||
                                    existing.contains('/') ||
                                    existing.contains(';') ||
                                    existing.contains('|')
                            }
                        val songEntity =
                            SongEntity(
                                id = track.songId,
                                title = track.title,
                                customTitle = existingSong?.customTitle,
                                customArtist = preservedCustomArtist,
                                duration = track.durationSeconds,
                                thumbnailUrl = existingSong?.thumbnailUrl ?: track.thumbnailUrl,
                                albumId = track.albumId,
                                albumName = track.albumName,
                                explicit = existingSong?.explicit ?: false,
                                year = existingSong?.year ?: track.year,
                                date = existingSong?.date,
                                dateModified = existingSong?.dateModified,
                                liked = existingSong?.liked ?: false,
                                likedDate = existingSong?.likedDate,
                                totalPlayTime = existingSong?.totalPlayTime ?: 0L,
                                inLibrary = existingSong?.inLibrary ?: now,
                                dateDownload = existingSong?.dateDownload,
                                isLocal = true,
                                libraryAddToken = existingSong?.libraryAddToken,
                                libraryRemoveToken = existingSong?.libraryRemoveToken,
                                lyricsOffset = existingSong?.lyricsOffset ?: 0,
                                romanizeLyrics = existingSong?.romanizeLyrics ?: true,
                                isDownloaded = existingSong?.isDownloaded ?: false,
                                isUploaded = true,
                                isVideo = false,
                                isEpisode = false,
                                playbackPosition = existingSong?.playbackPosition,
                                uploadEntityId = existingSong?.uploadEntityId,
                                isCached = false,
                                explicitness = existingSong?.explicitness,
                                isUnavailable = false,
                            )
                        batchSongs += songEntity
                        if (existingSong == null || existingSong != songEntity) {
                            addedOrUpdated++
                        }

                        track.artists.forEachIndexed { position, artist ->
                            batchSongArtists +=
                                SongArtistMap(
                                    songId = track.songId,
                                    artistId = artist.id,
                                    position = position,
                                )
                        }
                    }

                    // Upsert parent entities before SongArtistMap to satisfy foreign key constraints.
                    dao.upsertArtistEntities(batchArtists.values.toList())
                    dao.upsertAlbumEntities(batchAlbums.values.toList())
                    dao.upsertSongEntities(batchSongs)
                    dao.upsertSongArtists(batchSongArtists)
                }

                processed += chunk.size
                withContext(Dispatchers.Main) { onProgress(processed, total) }
            }

            val removedSongs =
                existingLocals
                    .filter { existing ->
                        existing.id.startsWith("$LOCAL_ID_PREFIX$DOC_URI_PREFIX") &&
                            existing.id !in scannedIds &&
                            (existing.inLibrary != null || existing.isUploaded)
                    }.map { it.copy(inLibrary = null, isUploaded = false, isUnavailable = true) }

            for (removedBatch in removedSongs.chunked(BATCH_SIZE)) {
                currentCoroutineContext().ensureActive()
                dao.upsertSongEntities(removedBatch)
            }

            ScanResult(
                totalFound = total,
                addedOrUpdated = addedOrUpdated,
                skippedFiles = skippedFiles,
                removedFromLibrary = removedSongs.size,
            )
        }

    private fun discoverAudioFiles(
        context: Context,
        treeUri: Uri,
        rootFolderName: String,
    ): List<DiscoveredAudioFile> {
        val rootDocId =
            try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: Exception) {
                throw FolderAccessException("Selected folder is no longer accessible.", e)
            }

        val rootDocUri =
            try {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            } catch (e: Exception) {
                throw FolderAccessException("Unable to read selected folder.", e)
            }

        // Verify the root folder exists and is readable before descending.
        try {
            val rootExists =
                context.contentResolver.query(
                    rootDocUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                    null,
                    null,
                    null,
                )?.use { it.moveToFirst() } ?: false
            if (!rootExists) {
                throw FolderAccessException("Selected folder was not found. Please pick a folder again.")
            }
        } catch (e: FolderAccessException) {
            throw e
        } catch (e: SecurityException) {
            throw FolderAccessException("Folder permission was denied or revoked.", e)
        } catch (e: Exception) {
            throw FolderAccessException("Unable to open selected folder.", e)
        }

        val results = mutableListOf<DiscoveredAudioFile>()
        val queue = ArrayDeque<Pair<String, String>>()
        val visitedDirs = HashSet<String>()
        queue.addLast(rootDocId to rootFolderName)
        visitedDirs += rootDocId

        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )

        while (queue.isNotEmpty()) {
            val (parentId, parentName) = queue.removeFirst()
            val childrenUri =
                try {
                    DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                } catch (_: Exception) {
                    continue
                }

            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    if (idCol < 0) return@use

                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(idCol) ?: continue
                        val displayName = (if (nameCol >= 0) cursor.getString(nameCol) else null)?.trim().orEmpty()
                        val mimeType = (if (mimeCol >= 0) cursor.getString(mimeCol) else null)?.trim()

                        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (visitedDirs.add(docId)) {
                                queue.addLast(docId to (displayName.ifEmpty { parentName }))
                            }
                        } else if (isSupportedAudioFile(displayName, mimeType)) {
                            val fileUri =
                                runCatching {
                                    DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                }.getOrNull() ?: continue
                            results +=
                                DiscoveredAudioFile(
                                    uri = fileUri,
                                    displayName = displayName,
                                    parentFolderName = parentName,
                                )
                        }
                    }
                }
            } catch (e: SecurityException) {
                if (parentId == rootDocId) {
                    throw FolderAccessException("Permission to read this folder was revoked.", e)
                }
            } catch (_: Exception) {
                // Skip unreadable subdirectories without aborting the rest of the scan.
            }
        }

        return results
    }

    private fun isSupportedAudioFile(
        displayName: String,
        mimeType: String?,
    ): Boolean {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext.isNotEmpty()) return ext in SUPPORTED_EXTENSIONS
        return mimeType?.substringBefore(';')?.trim()?.lowercase() in SUPPORTED_MIME_TYPES
    }

    private fun extractTrackMetadata(
        context: Context,
        file: DiscoveredAudioFile,
    ): ExtractedTrack? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, file.uri)

            val fallbackTitle =
                file.displayName
                    .substringBeforeLast('.')
                    .trim()
                    .ifEmpty { "Unknown Track" }
            val title =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: fallbackTitle

            val rawArtist =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            val rawAlbumArtist =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }

            val artistNames = splitArtists(rawArtist ?: rawAlbumArtist)
            val artists =
                artistNames.map { name ->
                    ExtractedArtist(
                        id = "$LOCAL_ARTIST_PREFIX${stableHash(name.lowercase())}",
                        name = name,
                    )
                }
            val displayArtist = artists.joinToString(", ") { it.name }

            val rawAlbum =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            val albumName = rawAlbum ?: file.parentFolderName.ifBlank { "Local Music" }
            val albumArtistKey = (rawAlbumArtist ?: artists.first().name).lowercase()

            val durationMs =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            val durationSeconds = (durationMs / 1000L).toInt().coerceAtLeast(1)

            val year =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                    ?.trim()
                    ?.take(4)
                    ?.toIntOrNull()

            val songId = encodeDocumentSongId(file.uri)
            val albumId = "$LOCAL_ALBUM_PREFIX${stableHash("${albumName.lowercase()}::$albumArtistKey")}"
            val thumbnailUrl =
                cacheAlbumArtIfAvailable(context, albumId) {
                    runCatching { retriever.embeddedPicture }.getOrNull()
                }

            ExtractedTrack(
                songId = songId,
                title = title,
                artists = artists,
                rawArtist = rawArtist,
                displayArtist = displayArtist,
                albumId = albumId,
                albumName = albumName,
                durationSeconds = durationSeconds,
                year = year,
                thumbnailUrl = thumbnailUrl,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun splitArtists(rawArtist: String?): List<String> {
        val cleaned = rawArtist?.trim()?.takeIf { it.isNotEmpty() } ?: return listOf("Unknown Artist")
        val normalized = ARTIST_PAREN_FEAT_REGEX.replace(cleaned) { match -> ", ${match.groupValues[1]}" }
        val parts =
            ARTIST_SPLIT_REGEX
                .split(normalized)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
        return parts.ifEmpty { listOf("Unknown Artist") }
    }

    private fun cacheAlbumArtIfAvailable(
        context: Context,
        albumId: String,
        readPicture: () -> ByteArray?,
    ): String? =
        runCatching {
            val artDir = File(context.filesDir, "local_album_art")
            if (!artDir.exists() && !artDir.mkdirs()) return null
            val artFile = File(artDir, "$albumId.jpg")
            if (artFile.exists() && artFile.length() > 0L) {
                return artFile.toURI().toString()
            }
            val bytes = readPicture()?.takeIf { it.isNotEmpty() } ?: return null
            artFile.writeBytes(bytes)
            artFile.toURI().toString()
        }.getOrNull()

    private fun encodeDocumentSongId(uri: Uri): String {
        val encoded =
            Base64.encodeToString(
                uri.toString().toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        return "$LOCAL_ID_PREFIX$DOC_URI_PREFIX$encoded"
    }

    private fun stableHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private data class DiscoveredAudioFile(
        val uri: Uri,
        val displayName: String,
        val parentFolderName: String,
    )

    private data class ExtractedArtist(
        val id: String,
        val name: String,
    )

    private data class ExtractedTrack(
        val songId: String,
        val title: String,
        val artists: List<ExtractedArtist>,
        val rawArtist: String?,
        val displayArtist: String,
        val albumId: String,
        val albumName: String,
        val durationSeconds: Int,
        val year: Int?,
        val thumbnailUrl: String?,
    )

    private data class AlbumAccumulator(
        val title: String,
        var year: Int?,
        var thumbnailUrl: String?,
        var songCount: Int = 0,
        var durationSec: Int = 0,
    )
}
