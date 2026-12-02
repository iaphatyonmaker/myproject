package com.iacreationart.vibe.data

import android.content.Context
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
)

object LyricsParser {

    private val timestampRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")

    fun parse(content: String): Lyrics {
        val timed = mutableListOf<LyricLine>()
        val untimed = mutableListOf<String>()
        var foundTimestamps = false

        content.lines().forEach { raw ->
            val matches = timestampRegex.findAll(raw).toList()
            if (matches.isNotEmpty()) {
                foundTimestamps = true
                val text = timestampRegex.replace(raw, "").trim()
                if (text.isNotEmpty()) {
                    matches.forEach { match ->
                        val minutes = match.groupValues[1].toLong()
                        val seconds = match.groupValues[2].toLong()
                        val fraction = match.groupValues[3]
                        val fractionMs = when (fraction.length) {
                            0 -> 0L
                            1 -> fraction.toLong() * 100
                            2 -> fraction.toLong() * 10
                            else -> fraction.take(3).toLong()
                        }
                        timed += LyricLine(
                            timeMs = minutes * 60000 + seconds * 1000 + fractionMs,
                            text = text,
                        )
                    }
                }
            } else if (raw.isNotBlank() && !raw.trim().startsWith("[")) {
                untimed += raw.trim()
            }
        }

        return if (foundTimestamps && timed.isNotEmpty()) {
            Lyrics(timed.sortedBy { it.timeMs }, synced = true)
        } else {
            Lyrics(untimed.map { LyricLine(-1L, it) }, synced = false)
        }
    }
}

object LyricsRepository {

    fun load(song: Song): Lyrics? {
        val content = loadSidecar(song) ?: loadEmbedded(song) ?: return null
        return parse(content)
    }

    fun loadExtended(context: Context, song: Song): Lyrics? {
        return load(song) ?: loadOnline(context, song)
    }

    fun loadOnline(context: Context, song: Song): Lyrics? {
        val cached = loadCached(context, song)
        if (cached != null) return parse(cached)
        val content = searchOnline(song) ?: return null
        saveToCache(context, song, content)
        return parse(content)
    }

    private fun parse(content: String): Lyrics? {
        val parsed = runCatching { LyricsParser.parse(content) }.getOrNull() ?: return null
        return if (parsed.lines.isEmpty()) null else parsed
    }

    private fun cacheFile(context: Context, song: Song): File {
        val dir = File(context.filesDir, "lyrics")
        if (!dir.isDirectory) dir.mkdirs()
        return File(dir, "${song.id}.lrc")
    }

    private fun loadCached(context: Context, song: Song): String? = runCatching {
        val file = cacheFile(context, song)
        if (file.isFile) file.readText() else null
    }.getOrNull()

    private fun saveToCache(context: Context, song: Song, content: String) {
        runCatching { cacheFile(context, song).writeText(content) }
    }

    fun searchOnline(song: Song): String? = runCatching {
        val title = song.title.trim()
        if (title.isBlank()) return@runCatching null
        val url = buildString {
            append("https://lrclib.net/api/search?track_name=")
            append(URLEncoder.encode(title, "UTF-8"))
            val artist = song.artist.trim()
            if (artist.isNotBlank()) {
                append("&artist_name=")
                append(URLEncoder.encode(artist, "UTF-8"))
            }
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "VibeMusic/1.0 (Android music player)")
            if (conn.responseCode != 200) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val array = JSONArray(body)
            for (i in 0 until array.length()) {
                val synced = array.getJSONObject(i).optString("syncedLyrics", "")
                if (synced.isNotBlank()) return@runCatching synced
            }
            for (i in 0 until array.length()) {
                val plain = array.getJSONObject(i).optString("plainLyrics", "")
                if (plain.isNotBlank()) return@runCatching plain
            }
            null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun loadSidecar(song: Song): String? {
        if (song.path.isBlank()) return null
        val base = song.path.substringBeforeLast('.')
        listOf("$base.lrc", "$base.LRC").forEach { candidate ->
            runCatching {
                val file = File(candidate)
                if (file.isFile) return file.readText()
            }
        }
        return null
    }

    private fun loadEmbedded(song: Song): String? {
        if (song.path.isBlank()) return null
        return runCatching {
            val audioFile = AudioFileIO.read(File(song.path))
            val tag = audioFile.tag
            val lyrics = tag?.getFirst(FieldKey.LYRICS)
            if (lyrics.isNullOrBlank()) null else lyrics
        }.getOrNull()
    }
}
