package com.iacreationart.vibe.data

data class CueTrack(
    val number: Int,
    val title: String,
    val performer: String,
    val file: String,
    val startMs: Long,
    val endMs: Long,
)

data class CueSheet(
    val album: String,
    val performer: String,
    val tracks: List<CueTrack>,
)

object CueParser {

    private val fileRegex = Regex("^FILE\\s+\"([^\"]*)\"", RegexOption.IGNORE_CASE)
    private val trackRegex = Regex("^TRACK\\s+(\\d{1,3})\\s+\\S+", RegexOption.IGNORE_CASE)
    private val indexRegex =
        Regex("^INDEX\\s+(\\d{2})\\s+(\\d{1,4}):(\\d{1,2}):(\\d{1,2})", RegexOption.IGNORE_CASE)
    private val titleRegex = Regex("^TITLE\\s+\"(.*)\"", RegexOption.IGNORE_CASE)
    private val performerRegex = Regex("^PERFORMER\\s+\"(.*)\"", RegexOption.IGNORE_CASE)

    private class RawTrack(val number: Int, val file: String) {
        var title = ""
        var performer = ""
        var startMs = -1L
        var preGapMs = -1L
    }

    fun parse(text: String): CueSheet? {
        val clean = text
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        var album = ""
        var performer = ""
        var currentFile = ""
        val raws = mutableListOf<RawTrack>()
        var current: RawTrack? = null

        for (line0 in clean.split('\n')) {
            val line = line0.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.length >= 4 && line.substring(0, 4).equals("REM ", ignoreCase = true)) continue
            when {
                line.startsWith("TITLE", true) && line.length > 6 && line[5] == ' ' -> {
                    val v = quoted(line) ?: continue
                    val c = current
                    if (c != null) c.title = v else album = v
                }
                line.startsWith("PERFORMER", true) && line.length > 10 && line[9] == ' ' -> {
                    val v = quoted(line) ?: continue
                    val c = current
                    if (c != null) c.performer = v else performer = v
                }
                line.startsWith("FILE", true) && line.length > 5 && line[4] == ' ' -> {
                    currentFile = fileRegex.find(line)?.groupValues?.get(1) ?: currentFile
                }
                line.startsWith("TRACK", true) && line.length > 6 && line[5] == ' ' -> {
                    val m = trackRegex.find(line) ?: continue
                    val no = m.groupValues[1].toIntOrNull() ?: continue
                    current = RawTrack(no, currentFile).also { raws.add(it) }
                }
                line.startsWith("INDEX", true) && line.length > 6 && line[5] == ' ' -> {
                    val m = indexRegex.find(line) ?: continue
                    val c = current ?: continue
                    val idx = m.groupValues[1].toIntOrNull() ?: continue
                    val ms = toMs(m.groupValues[2], m.groupValues[3], m.groupValues[4])
                    if (idx == 1) {
                        c.startMs = ms
                    } else if (idx == 0) {
                        c.preGapMs = ms
                    }
                }
            }
        }

        val tracks = mutableListOf<CueTrack>()
        for (i in raws.indices) {
            val r = raws[i]
            if (r.startMs < 0) continue
            val next = raws.getOrNull(i + 1)
            val endMs = if (next != null && next.file == r.file) {
                if (next.preGapMs >= 0) next.preGapMs else next.startMs
            } else {
                0L
            }
            tracks += CueTrack(
                number = r.number,
                title = r.title.ifEmpty { "Track ${r.number}" },
                performer = r.performer,
                file = r.file,
                startMs = r.startMs,
                endMs = endMs,
            )
        }
        if (tracks.isEmpty()) return null
        return CueSheet(album, performer, tracks)
    }

    private fun quoted(line: String): String? {
        val a = line.indexOf('"')
        val b = line.lastIndexOf('"')
        if (a < 0 || b <= a) return null
        return line.substring(a + 1, b)
    }

    private fun toMs(mm: String, ss: String, ff: String): Long =
        (mm.toLong() * 60L + ss.toLong()) * 1000L + ff.toLong() * 1000L / 75L
}
