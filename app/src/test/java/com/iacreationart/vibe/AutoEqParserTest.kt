package com.iacreationart.vibe

import com.iacreationart.vibe.playback.AutoEqParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEqParserTest {

    @Test
    fun parsesAutoEqParametricTxt() {
        val text = """
            # AutoEq profile
            Filters: Peaking EQ at 20 Hz, Gain 0.3 dB, Q 0.7
                     Peaking EQ at 30 Hz, Gain -0.4 dB, Q 0.7
                     Peaking EQ at 1500 Hz, Gain 1.2 dB, Q 1.4
        """.trimIndent()
        val filters = AutoEqParser.parse(text)
        assertEquals(3, filters.size)
        assertEquals(20f, filters[0].hz, 0.01f)
        assertEquals(0.3f, filters[0].gainDb, 0.001f)
        assertEquals(0.7f, filters[0].q, 0.001f)
        assertEquals(30f, filters[1].hz, 0.01f)
        assertEquals(-0.4f, filters[1].gainDb, 0.001f)
        assertEquals(1500f, filters[2].hz, 0.01f)
        assertEquals(1.4f, filters[2].q, 0.001f)
    }

    @Test
    fun parsesShelfWithoutEqWord() {
        val text = "Filters: Peaking EQ at 20 Hz, Gain 0.3 dB, Q 0.7\n" +
            "         Low Shelf at 40 Hz, Gain 5.6 dB, Q 0.7\n" +
            "         High Shelf at 12000 Hz, Gain -2.0 dB, Q 0.7"
        val filters = AutoEqParser.parse(text)
        assertEquals(3, filters.size)
        assertEquals(40f, filters[1].hz, 0.01f)
        assertEquals(5.6f, filters[1].gainDb, 0.001f)
        assertEquals(12000f, filters[2].hz, 0.01f)
        assertEquals(-2.0f, filters[2].gainDb, 0.001f)
    }

    @Test
    fun ignoresGarbageLines() {
        val text = "random text\n123\nPeaking EQ at abc Hz\n\nFilters: Peaking EQ at 100 Hz, Gain 2.0 dB, Q 0.7"
        val filters = AutoEqParser.parse(text)
        assertEquals(1, filters.size)
        assertEquals(100f, filters[0].hz, 0.01f)
        assertEquals(2.0f, filters[0].gainDb, 0.001f)
    }

    @Test
    fun emptyTextGivesNoFilters() {
        assertTrue(AutoEqParser.parse("").isEmpty())
        assertTrue(AutoEqParser.parse("nothing here").isEmpty())
    }

    @Test
    fun gainsWithoutDbStillParse() {
        val text = "Peaking EQ at 500 Hz"
        val filters = AutoEqParser.parse(text)
        assertEquals(1, filters.size)
        assertEquals(500f, filters[0].hz, 0.01f)
        assertEquals(0f, filters[0].gainDb, 0.001f)
        assertEquals(0.7f, filters[0].q, 0.001f)
    }
}
