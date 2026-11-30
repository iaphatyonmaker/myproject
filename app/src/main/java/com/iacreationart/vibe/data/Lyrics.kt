package com.iacreationart.vibe.data

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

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
        val parsed = runCatching { LyricsParser.parse(content) }.getOrNull() ?: return null
        return if (parsed.lines.isEmpty()) null else parsed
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
