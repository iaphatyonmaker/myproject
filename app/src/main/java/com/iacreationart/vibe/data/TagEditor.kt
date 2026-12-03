package com.iacreationart.vibe.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

@Serializable
private data class TagBackup(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val savedAt: Long,
)

object TagEditor {

    fun save(
        context: Context,
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String,
    ): Result<Unit> = runCatching {
        if (title.isBlank()) error("Título vacío")
        backupCurrentTags(context, song)
        runCatching {
            val file = File(song.path)
            if (file.isFile && file.canWrite()) {
                val audioFile = AudioFileIO.read(file)
                val tag = audioFile.tag ?: audioFile.createDefaultTag()
                tag.setField(FieldKey.TITLE, title)
                if (artist.isNotBlank()) tag.setField(FieldKey.ARTIST, artist)
                if (album.isNotBlank()) tag.setField(FieldKey.ALBUM, album)
                if (genre.isNotBlank()) tag.setField(FieldKey.GENRE, genre)
                audioFile.commit()
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, title)
            if (artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
            if (album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, album)
        }
        context.contentResolver.update(song.playbackUri, values, null, null)
        requestRescan(context, song)
    }

    fun hasBackup(context: Context, songId: Long): Boolean =
        loadBackups(context).containsKey(songId.toString())

    fun restore(context: Context, song: Song): Result<Unit> = runCatching {
        val backup = loadBackups(context)[song.id.toString()] ?: error("Sin backup")
        runCatching {
            val file = File(song.path)
            if (file.isFile && file.canWrite()) {
                val audioFile = AudioFileIO.read(file)
                val tag = audioFile.tag ?: audioFile.createDefaultTag()
                tag.setField(FieldKey.TITLE, backup.title)
                if (backup.artist.isNotBlank()) tag.setField(FieldKey.ARTIST, backup.artist)
                if (backup.album.isNotBlank()) tag.setField(FieldKey.ALBUM, backup.album)
                if (backup.genre.isNotBlank()) tag.setField(FieldKey.GENRE, backup.genre)
                audioFile.commit()
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, backup.title)
            if (backup.artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, backup.artist)
            if (backup.album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, backup.album)
        }
        context.contentResolver.update(song.playbackUri, values, null, null)
        requestRescan(context, song)
        storeBackups(context, loadBackups(context).toMutableMap().apply { remove(song.id.toString()) })
    }

    private fun backupFile(context: Context): File = File(context.filesDir, "tag_backups.json")

    private fun loadBackups(context: Context): Map<String, TagBackup> = runCatching {
        val file = backupFile(context)
        if (!file.isFile) return emptyMap()
        Json.decodeFromString<Map<String, TagBackup>>(file.readText())
    }.getOrDefault(emptyMap())

    private fun storeBackups(context: Context, backups: Map<String, TagBackup>) {
        runCatching { backupFile(context).writeText(Json.encodeToString(backups)) }
    }

    private fun readGenreTag(file: File): String = runCatching {
        AudioFileIO.read(file).tag?.getFirst(FieldKey.GENRE).orEmpty()
    }.getOrDefault("")

    private fun backupCurrentTags(context: Context, song: Song) {
        val file = File(song.path)
        val backups = loadBackups(context).toMutableMap()
        backups[song.id.toString()] = TagBackup(
            path = song.path,
            title = song.title,
            artist = song.artist,
            album = song.album,
            genre = if (file.isFile) readGenreTag(file) else "",
            savedAt = System.currentTimeMillis(),
        )
        storeBackups(context, backups)
    }

    private fun requestRescan(context: Context, song: Song) {
        if (song.path.isBlank()) return
        runCatching { MediaScannerConnection.scanFile(context, arrayOf(song.path), null, null) }
    }
}
