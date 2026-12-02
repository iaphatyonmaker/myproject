package com.iacreationart.vibe.data

import android.content.Context
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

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

    private const val DURATION_TOLERANCE_S = 3.0

    private val titleNoiseRegex = Regex(
        "\\((?:[^)]*(?:remaster|feat\\.?|ft\\.?|version|edit|mix|live|mono|stereo|deluxe|anniversary|acoustic|radio)[^)]*)\\)" +
            "|\\[(?:[^\\]]*(?:remaster|feat\\.?|ft\\.?|version|edit|mix|live|mono|stereo|deluxe|anniversary|acoustic|radio)[^\\]]*)\\]" +
            "|[-\u2013]\\s*(?:feat\\.?|ft\\.?|with)\\s+.*$",
        RegexOption.IGNORE_CASE,
    )

    fun searchOnline(song: Song): String? = runCatching {
        val title = song.title.trim()
        if (title.isBlank()) return@runCatching null
        val artist = song.artist.trim()

        fetchExactMatch(title, artist, song.album.trim(), song)?.let { return@runCatching it }

        val titles = LinkedHashSet<String>().apply {
            add(title)
            cleanTitle(title)?.let { add(it) }
        }
        for (candidate in titles) {
            searchListed(candidate, artist, song)?.let { return@runCatching it }
        }
        null
    }.getOrNull()

    internal fun cleanTitle(title: String): String? =
        title.replace(titleNoiseRegex, "").trim().takeIf { cleaned ->
            cleaned.isNotBlank() && !cleaned.equals(title.trim(), ignoreCase = true)
        }

    private fun fetchExactMatch(title: String, artist: String, album: String, song: Song): String? {
        if (artist.isBlank()) return null
        val url = buildString {
            append("https://lrclib.net/api/get?artist_name=")
            append(URLEncoder.encode(artist, "UTF-8"))
            append("&track_name=")
            append(URLEncoder.encode(title, "UTF-8"))
            if (album.isNotBlank()) {
                append("&album_name=")
                append(URLEncoder.encode(album, "UTF-8"))
            }
            if (song.durationMs > 0) {
                append("&track_duration=")
                append(song.durationMs / 1000)
            }
        }
        val body = httpGet(url) ?: return null
        val obj = JSONObject(body)
        obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() }?.let { return it }
        return obj.optString("plainLyrics", "").takeIf { it.isNotBlank() }
    }

    private data class LrcCandidate(val synced: String?, val plain: String?, val durationS: Double)

    private fun searchListed(title: String, artist: String, song: Song): String? {
        val url = buildString {
            append("https://lrclib.net/api/search?track_name=")
            append(URLEncoder.encode(title, "UTF-8"))
            if (artist.isNotBlank()) {
                append("&artist_name=")
                append(URLEncoder.encode(artist, "UTF-8"))
            }
        }
        val body = httpGet(url) ?: return null
        val array = JSONArray(body)
        val candidates = (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            LrcCandidate(
                synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() },
                plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() },
                durationS = obj.optDouble("duration", Double.NaN),
            )
        }.filter { it.synced != null || it.plain != null }
        if (candidates.isEmpty()) return null

        val targetS = if (song.durationMs > 0) song.durationMs / 1000.0 else Double.NaN
        val durationMatches = { candidate: LrcCandidate ->
            !targetS.isNaN() && !candidate.durationS.isNaN() &&
                abs(candidate.durationS - targetS) <= DURATION_TOLERANCE_S
        }

        candidates.firstOrNull { it.synced != null && durationMatches(it) }?.let { return it.synced }
        candidates.firstOrNull { durationMatches(it) }?.let { return it.synced ?: it.plain }
        candidates.firstOrNull { it.synced != null }?.let { return it.synced }
        return candidates.firstOrNull()?.plain
    }

    private fun httpGet(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "VibeMusic/1.0 (Android music player)")
            if (conn.responseCode != 200) return null
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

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
