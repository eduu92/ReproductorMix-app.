package com.example.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue

class AudioRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val unknownArtistFallback: String
        get() = context.getString(R.string.unknown_artist)

    private val unknownAlbumFallback: String
        get() = context.getString(R.string.unknown_album)

    private val unknownTitleFallback: String
        get() = context.getString(R.string.unknown_title)

    fun loadBuiltInDemoSongs(): List<Song> {
        val packageName = context.packageName
        val albumName = context.getString(R.string.demo_album_name)
        return listOf(
            Song(
                id = DEMO_SONG_1_ID,
                title = context.getString(R.string.demo_song_1_title),
                artist = context.getString(R.string.demo_song_1_artist),
                album = albumName,
                durationMs = 40_000L,
                contentUri = Uri.parse("android.resource://$packageName/${R.raw.demo_ritmo_urbano}"),
                albumArtUri = null,
                isDemo = true,
            ),
            Song(
                id = DEMO_SONG_2_ID,
                title = context.getString(R.string.demo_song_2_title),
                artist = context.getString(R.string.demo_song_2_artist),
                album = albumName,
                durationMs = 40_000L,
                contentUri = Uri.parse("android.resource://$packageName/${R.raw.demo_acustico_lofi}"),
                albumArtUri = null,
                isDemo = true,
            ),
        )
    }

    suspend fun loadSavedPickedSongs(): List<Song> = withContext(Dispatchers.IO) {
        val savedUris = prefs.getStringSet(KEY_PICKED_URIS, emptySet()).orEmpty()
        val songs = mutableListOf<Song>()
        val validUris = mutableSetOf<String>()

        savedUris.forEach { rawUri ->
            val uri = Uri.parse(rawUri)
            val resolved = resolvePickedSong(uri)
            if (resolved != null) {
                songs.add(resolved)
                validUris.add(rawUri)
            }
        }

        if (validUris.size != savedUris.size) {
            prefs.edit().putStringSet(KEY_PICKED_URIS, validUris).apply()
        }

        songs
    }

    suspend fun resolvePickedSongs(uris: List<Uri>): List<Song> = withContext(Dispatchers.IO) {
        val resolvedSongs = mutableListOf<Song>()
        val currentSaved = prefs.getStringSet(KEY_PICKED_URIS, emptySet()).orEmpty().toMutableSet()
        var savedChanged = false

        uris.forEach { uri ->
            val persistable = tryTakePersistablePermission(uri)
            val song = resolvePickedSong(uri)
            if (song != null) {
                resolvedSongs.add(song)
                if (persistable && currentSaved.add(uri.toString())) {
                    savedChanged = true
                }
            }
        }

        if (savedChanged) {
            prefs.edit().putStringSet(KEY_PICKED_URIS, currentSaved).apply()
        }

        resolvedSongs
    }

    private fun tryTakePersistablePermission(uri: Uri): Boolean {
        return try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun resolvePickedSong(uri: Uri): Song? {
        val fallbackName = queryDisplayName(uri)
            ?.substringBeforeLast('.')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var durationMs = 0L

        val retriever = MediaMetadataRetriever()
        val metadataAccessible = try {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
            durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            true
        } catch (_: Exception) {
            false
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Safe to ignore release error.
            }
        }

        if (!metadataAccessible && fallbackName == null) {
            return null
        }

        val cleanTitle = title?.takeIf { it.isNotEmpty() } ?: fallbackName ?: unknownTitleFallback
        val cleanArtist = artist
            ?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) }
            ?: unknownArtistFallback
        val cleanAlbum = album
            ?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) }
            ?: unknownAlbumFallback

        // Keep picked song IDs negative so they never collide with positive MediaStore IDs.
        val stableId = -1_000L - (uri.toString().hashCode().toLong().absoluteValue)

        return Song(
            id = stableId,
            title = cleanTitle,
            artist = cleanArtist,
            album = cleanAlbum,
            durationMs = durationMs,
            contentUri = uri,
            albumArtUri = null,
            isDemo = false,
        )
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadDeviceSongs(): List<Song> = withContext(Dispatchers.IO) {
        val musicSongs = queryAudio(
            selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0",
            selectionArgs = null,
        )
        if (musicSongs.isNotEmpty()) {
            return@withContext musicSongs
        }

        // Fallback for audio files saved in folders where IS_MUSIC is not tagged.
        queryAudio(
            selection = buildString {
                append("${MediaStore.Audio.Media.IS_ALARM} = 0 ")
                append("AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 ")
                append("AND ${MediaStore.Audio.Media.IS_RINGTONE} = 0 ")
                append("AND ${MediaStore.Audio.Media.DURATION} >= 3000")
            },
            selectionArgs = null,
        )
    }

    private fun queryAudio(
        selection: String?,
        selectionArgs: Array<String>?,
    ): List<Song> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
        )
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        val albumArtBaseUri = Uri.parse("content://media/external/audio/albumart")
        val songs = mutableListOf<Song>()

        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val rawTitle = cursor.getString(titleCol)?.trim()
                val rawArtist = cursor.getString(artistCol)?.trim()
                val rawAlbum = cursor.getString(albumCol)?.trim()
                val albumId = cursor.getLong(albumIdCol)
                val duration = cursor.getLong(durationCol).coerceAtLeast(0L)

                val title = rawTitle?.takeIf { it.isNotEmpty() } ?: unknownTitleFallback
                val artist = rawArtist
                    ?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) }
                    ?: unknownArtistFallback
                val album = rawAlbum
                    ?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) }
                    ?: unknownAlbumFallback

                val contentUri = ContentUris.withAppendedId(collection, id)
                val albumArtUri = if (albumId > 0L) {
                    ContentUris.withAppendedId(albumArtBaseUri, albumId)
                } else {
                    null
                }

                songs.add(
                    Song(
                        id = id,
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = duration,
                        contentUri = contentUri,
                        albumArtUri = albumArtUri,
                        isDemo = false,
                    )
                )
            }
        }
        return songs
    }

    private companion object {
        const val PREFS_NAME = "reproductor_mix_prefs"
        const val KEY_PICKED_URIS = "picked_audio_uris"
        const val DEMO_SONG_1_ID = -101L
        const val DEMO_SONG_2_ID = -102L
    }
}
