package com.iacreationart.vibe.data

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.AbstractTextFrameBody
import java.io.File

object ReplayGainReader {

    fun trackGainDb(song: Song): Float? {
        val path = song.path
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return runCatching {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag ?: return null
            readFromTag(tag)
        }.getOrNull()
    }

    private fun readFromTag(tag: org.jaudiotagger.tag.Tag): Float? {
        val id3 = tag as? AbstractID3v2Tag
        if (id3 != null) {
            val frames = runCatching { id3.getFields("TXXX") }.getOrNull() ?: return null
            for (frame in frames) {
                val body = runCatching { frame.body as? AbstractTextFrameBody }.getOrNull() ?: continue
                if (body.description.equals("REPLAYGAIN_TRACK_GAIN", ignoreCase = true)) {
                    return parseGainDb(body.text)
                }
            }
            return null
        }
        return parseGainDb(runCatching { tag.getFirst("REPLAYGAIN_TRACK_GAIN") }.getOrNull())
    }

    private fun parseGainDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace('\u2212', '-')
            .replace(',', '.')
            .trim()
            .removeSuffix("dB")
            .removeSuffix("db")
            .removeSuffix("DB")
            .trim()
        return cleaned.toFloatOrNull()?.coerceIn(-24f, 24f)
    }
}
