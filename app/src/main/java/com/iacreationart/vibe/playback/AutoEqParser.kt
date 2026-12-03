package com.iacreationart.vibe.playback

object AutoEqParser {
    data class Filter(val hz: Float, val gainDb: Float, val q: Float)

    private val lineRegex = Regex(
        pattern = "(?i)(peaking|low\\s+shelf|high\\s+shelf)\\s+(?:EQ\\s+)?at\\s+" +
            "([0-9]+(?:\\.[0-9]+)?)\\s*Hz" +
            "(?:.*?gain\\s+(-?[0-9]+(?:\\.[0-9]+)?)\\s*dB)?" +
            "(?:.*?Q\\s+([0-9]+(?:\\.[0-9]+)?))?",
    )

    fun parse(text: String): List<Filter> {
        val filters = ArrayList<Filter>()
        for (line in text.lineSequence()) {
            val m = lineRegex.find(line) ?: continue
            val hz = m.groupValues[2].toFloatOrNull() ?: continue
            val gain = m.groupValues[3].toFloatOrNull() ?: 0f
            val q = m.groupValues[4].toFloatOrNull() ?: 0.7f
            filters.add(Filter(hz, gain, q))
        }
        return filters
    }
}
