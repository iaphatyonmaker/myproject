package com.iacreationart.vibe.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val artistId: Long,
    val durationMs: Long,
    val track: Int,
    val year: Int,
    val folder: String,
    val path: String = "",
    val sizeBytes: Long,
    val mimeType: String,
    val externalUri: String? = null,
    val cueStartMs: Long = 0,
    val cueEndMs: Long = 0,
)

val Song.playbackUri: Uri
    get() = externalUri?.let(Uri::parse)
        ?: ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

fun albumArtUri(albumId: Long): Uri =
    ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

data class Album(
    val id: Long,
    val name: String,
    val artist: String,
    val songs: List<Song>,
)

data class Artist(
    val id: Long,
    val name: String,
    val songs: List<Song>,
)

data class Folder(
    val path: String,
    val name: String,
    val songs: List<Song>,
)

data class Genre(
    val name: String,
    val songs: List<Song>,
)
