package com.iacreationart.vibe.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

object TagEditor {

    fun save(context: Context, song: Song, title: String, artist: String, album: String): Result<Unit> = runCatching {
        if (title.isBlank()) error("Título vacío")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val file = File(song.path)
            if (file.isFile) {
                val audioFile = AudioFileIO.read(file)
                val tag = audioFile.tag ?: audioFile.createDefaultTag()
                tag.setField(FieldKey.TITLE, title)
                if (artist.isNotBlank()) tag.setField(FieldKey.ARTIST, artist)
                if (album.isNotBlank()) tag.setField(FieldKey.ALBUM, album)
                audioFile.commit()
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, title)
            if (artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
            if (album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, album)
        }
        context.contentResolver.update(song.playbackUri, values, null, null)
    }
}
