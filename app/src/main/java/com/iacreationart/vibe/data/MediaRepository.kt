package com.iacreationart.vibe.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream

object MediaRepository {

    private const val MIN_DURATION_MS = 30_000L

    fun loadSongs(context: Context): List<Song> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.ARTIST_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
        )
        val selection =
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= ?"
        val selectionArgs = arrayOf(MIN_DURATION_MS.toString())
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val songs = mutableListOf<Song>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val artistIdIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST_ID)
            val durationIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val yearIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)

            while (cursor.moveToNext()) {
                val path = cursor.getString(dataIdx) ?: continue
                songs += Song(
                    id = cursor.getLong(idIdx),
                    title = cursor.getString(titleIdx) ?: path.substringAfterLast('/'),
                    artist = cursor.getString(artistIdx) ?: "",
                    album = cursor.getString(albumIdx) ?: "",
                    albumId = cursor.getLong(albumIdIdx),
                    artistId = cursor.getLong(artistIdIdx),
                    durationMs = cursor.getLong(durationIdx),
                    track = cursor.getInt(trackIdx) % 1000,
                    year = cursor.getInt(yearIdx),
                    folder = path.substringBeforeLast('/', ""),
                    path = path,
                    sizeBytes = cursor.getLong(sizeIdx),
                    mimeType = cursor.getString(mimeIdx) ?: "",
                )
            }
        }
        val knownPaths = songs.mapTo(HashSet()) { it.path }
        songs += scanDsdFiles(context, knownPaths)
        applyCueSheets(context, songs)
        return songs.sortedBy { it.title.lowercase() }
    }

    private val cueAudioExts = setOf(
        "flac", "wav", "ape", "mp3", "m4a", "aac", "ogg", "opus", "wv", "aiff", "aif",
    )

    private fun applyCueSheets(context: Context, songs: MutableList<Song>) {
        val cuePaths = mutableListOf<String>()
        val projection = arrayOf(MediaStore.Files.FileColumns.DATA)
        runCatching {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                "${MediaStore.Files.FileColumns.DATA} LIKE ?",
                arrayOf("%.cue"),
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                while (cursor.moveToNext()) {
                    val p = cursor.getString(idx) ?: continue
                    if (p.isNotEmpty()) cuePaths += p
                }
            }
        }
        if (cuePaths.isEmpty()) return
        val byPath = songs.associateBy { it.path.lowercase() }
        val toHide = mutableSetOf<String>()
        val virtual = mutableListOf<Song>()
        for (cuePath in cuePaths) {
            val cueFile = File(cuePath)
            val sheet = readCueSheet(cueFile) ?: continue
            val dir = cueFile.parent ?: continue
            for (t in sheet.tracks) {
                val audio = resolveCueAudio(File(dir), t.file) ?: continue
                val backing = byPath[audio.absolutePath.lowercase()]
                val id = -((cuePath + "#" + t.number).hashCode().toLong() and 0x7FFFFFFFL)
                val duration = when {
                    t.endMs > 0 -> t.endMs - t.startMs
                    backing != null -> backing.durationMs - t.startMs
                    else -> 0L
                }
                virtual += Song(
                    id = id,
                    title = t.title,
                    artist = t.performer.ifEmpty {
                        sheet.performer.ifEmpty { backing?.artist ?: "" }
                    },
                    album = sheet.album.ifEmpty { backing?.album ?: "" },
                    albumId = backing?.albumId ?: 0L,
                    artistId = backing?.artistId ?: 0L,
                    durationMs = duration.coerceAtLeast(0L),
                    track = t.number,
                    year = backing?.year ?: 0,
                    folder = dir,
                    path = audio.absolutePath,
                    sizeBytes = backing?.sizeBytes ?: audio.length(),
                    mimeType = backing?.mimeType ?: mimeForExt(audio.extension),
                    externalUri = backing?.externalUri ?: "file://${audio.absolutePath}",
                    cueStartMs = t.startMs,
                    cueEndMs = t.endMs,
                )
                if (backing != null) toHide += backing.path
            }
        }
        if (toHide.isNotEmpty()) {
            songs.removeAll { it.path in toHide }
        }
        songs += virtual
    }

    private fun readCueSheet(file: File): CueSheet? {
        if (!file.canRead()) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        var text = String(bytes, Charsets.UTF_8)
        if (text.contains('\uFFFD')) text = String(bytes, Charsets.ISO_8859_1)
        return runCatching { CueParser.parse(text) }.getOrNull()
    }

    private fun resolveCueAudio(dir: File, name: String): File? {
        if (name.isEmpty()) return null
        val direct = File(dir, name)
        if (direct.isFile && direct.canRead() &&
            direct.extension.lowercase() in cueAudioExts
        ) {
            return direct
        }
        val target = name.lowercase()
        val children = dir.listFiles() ?: return null
        for (c in children) {
            if (!c.isFile || !c.canRead()) continue
            if (c.name.lowercase() == target && c.extension.lowercase() in cueAudioExts) return c
        }
        return null
    }

    private fun mimeForExt(ext: String): String = when (ext.lowercase()) {
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "ape" -> "audio/ape"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wv" -> "audio/wavpack"
        else -> "audio/*"
    }

    private fun scanDsdFiles(context: Context, knownPaths: MutableSet<String>): List<Song> {
        val found = mutableListOf<Pair<String, Long>>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
        )
        for (ext in arrayOf("dsf", "dff")) {
            runCatching {
                context.contentResolver.query(
                    MediaStore.Files.getContentUri("external"),
                    projection,
                    "${MediaStore.Files.FileColumns.DATA} LIKE ?",
                    arrayOf("%.$ext"),
                    null,
                )?.use { cursor ->
                    val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                    val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                    while (cursor.moveToNext()) {
                        val path = cursor.getString(dataIdx) ?: continue
                        if (path.isEmpty() || !knownPaths.add(path)) continue
                        found += path to cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        for (dir in context.getExternalFilesDir(null)?.let { listOf(it) } ?: emptyList()) {
            findDsdRecursive(dir, found, knownPaths)
        }
        val songs = mutableListOf<Song>()
        for ((path, size) in found) {
            val file = File(path)
            if (!file.canRead()) continue
            val dsd = parseDsdHeader(file)
            if (dsd == null || dsd.durationMs < MIN_DURATION_MS) continue
            val name = file.nameWithoutExtension
            songs += Song(
                id = -(path.hashCode().toLong() and 0x7FFFFFFFL),
                title = name,
                artist = "",
                album = "",
                albumId = 0L,
                artistId = 0L,
                durationMs = dsd.durationMs,
                track = 0,
                year = 0,
                folder = path.substringBeforeLast('/', ""),
                path = path,
                sizeBytes = if (size > 0) size else file.length(),
                mimeType = "audio/dsd",
                externalUri = "file://$path",
            )
        }
        return songs
    }

    private fun findDsdRecursive(
        dir: File?,
        found: MutableList<Pair<String, Long>>,
        known: MutableSet<String>,
    ) {
        val files = dir?.listFiles() ?: return
        for (f in files) {
            if (f.isDirectory) {
                findDsdRecursive(f, found, known)
            } else {
                val lower = f.name.lowercase()
                if ((lower.endsWith(".dsf") || lower.endsWith(".dff")) && known.add(f.absolutePath)) {
                    found += f.absolutePath to f.length()
                }
            }
        }
    }

    private fun computePcmRate(dsdRate: Int): Int {
        var r = dsdRate / 8
        while (r > 176400) r /= 2
        return r
    }

    private fun parseDsdHeader(file: File): DsdInfo? {
        return runCatching {
            FileInputStream(file).use { fis ->
                val head = ByteArray(4096)
                var off = 0
                while (off < head.size) {
                    val n = fis.read(head, off, head.size - off)
                    if (n < 0) break
                    off += n
                }
                if (off < 92) return null
                if (String(head, 0, 4, Charsets.US_ASCII) == "DSD " &&
                    String(head, 28, 4, Charsets.US_ASCII) == "fmt "
                ) {
                    val rate = readLeInt(head, 56)
                    val sampleCount = readLeLong(head, 64)
                    if (rate % 176400 != 0 || sampleCount <= 0) return null
                    val pcmRate = computePcmRate(rate)
                    if (pcmRate <= 0) return null
                    val frames = sampleCount / (rate / pcmRate)
                    return DsdInfo(rate, frames * 1000L / pcmRate)
                }
                if (String(head, 0, 4, Charsets.US_ASCII) == "FRM8") {
                    val rate = findDffValue(head, off, "FS  ")
                    val channels = findDffValue(head, off, "CHAN")
                    if (rate <= 0 || rate % 176400 != 0) return null
                    if (channels !in 1..8) return null
                    val dataSize = findDffDataSize(head, off)
                    if (dataSize <= 0) return null
                    val pcmRate = computePcmRate(rate)
                    val frames = dataSize / channels * 8 / (rate / pcmRate)
                    return DsdInfo(rate, frames * 1000L / pcmRate)
                }
                null
            }
        }.getOrNull()
    }

    private fun findDffValue(head: ByteArray, limit: Int, id: String): Int {
        var i = 0
        while (i + 20 <= limit) {
            if (String(head, i, 4, Charsets.US_ASCII) == id) {
                return readBeInt(head, i + 12)
            }
            i += 4
        }
        return -1
    }

    private fun findDffDataSize(head: ByteArray, limit: Int): Long {
        var i = 16
        while (i + 20 <= limit) {
            if (String(head, i, 4, Charsets.US_ASCII) == "DSD ") {
                return readBeLong(head, i + 4)
            }
            i += 4
        }
        return -1L
    }

    private fun readLeInt(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readLeLong(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private fun readBeInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readBeLong(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private data class DsdInfo(val dsdRate: Int, val durationMs: Long)

    fun loadGenres(context: Context, songs: List<Song>): List<Genre> {
        val byId = songs.associateBy { it.id }
        val genres = mutableListOf<Genre>()
        context.contentResolver.query(
            MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
            null,
            null,
            "${MediaStore.Audio.Genres.NAME} COLLATE NOCASE ASC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
            while (cursor.moveToNext()) {
                val genreId = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx)?.trim() ?: ""
                if (genreId <= 0 || name.isEmpty()) continue
                val memberIds = mutableListOf<Long>()
                val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", genreId)
                context.contentResolver.query(
                    membersUri,
                    arrayOf(MediaStore.Audio.Media._ID),
                    null,
                    null,
                    null,
                )?.use { members ->
                    while (members.moveToNext()) {
                        memberIds += members.getLong(0)
                    }
                }
                val genreSongs = memberIds.mapNotNull { byId[it] }
                if (genreSongs.isNotEmpty()) {
                    genres += Genre(name, genreSongs.sortedBy { it.title.lowercase() })
                }
            }
        }
        return genres
    }
}
