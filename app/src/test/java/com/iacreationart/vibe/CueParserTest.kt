package com.iacreationart.vibe

import com.iacreationart.vibe.data.CueParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueParserTest {

    @Test
    fun parsesSingleFileWithPreGaps() {
        val cue = """
            REM GENRE Rock
            REM DATE 1994
            PERFORMER "Artist Name"
            TITLE "Album Title"
            FILE "album.flac" WAVE
              TRACK 01 AUDIO
                TITLE "First Track"
                PERFORMER "Artist Name"
                INDEX 00 00:00:00
                INDEX 01 00:02:00
              TRACK 02 AUDIO
                TITLE "Second Track"
                INDEX 00 05:30:37
                INDEX 01 05:32:00
              TRACK 03 AUDIO
                TITLE "Third Track"
                INDEX 00 09:00:00
                INDEX 01 09:01:10
        """.trimIndent()

        val sheet = CueParser.parse(cue)!!
        assertEquals("Album Title", sheet.album)
        assertEquals("Artist Name", sheet.performer)
        assertEquals(3, sheet.tracks.size)

        val t1 = sheet.tracks[0]
        assertEquals(1, t1.number)
        assertEquals("First Track", t1.title)
        assertEquals(2_000L, t1.startMs)
        assertEquals(330_000L + 493L, t1.endMs)

        val t2 = sheet.tracks[1]
        assertEquals(2, t2.number)
        assertEquals("Second Track", t2.title)
        assertEquals(332_000L, t2.startMs)
        assertEquals(540_000L, t2.endMs)

        val t3 = sheet.tracks[2]
        assertEquals(3, t3.number)
        assertEquals(541_133L, t3.startMs)
        assertEquals(0L, t3.endMs)
    }

    @Test
    fun endsAtNextIndex01WhenNoPreGap() {
        val cue = """
            TITLE "X"
            FILE "a.flac" WAVE
              TRACK 01 AUDIO
                TITLE "A"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "B"
                INDEX 01 03:00:00
        """.trimIndent()
        val sheet = CueParser.parse(cue)!!
        assertEquals(0L, sheet.tracks[0].startMs)
        assertEquals(180_000L, sheet.tracks[0].endMs)
        assertEquals(180_000L, sheet.tracks[1].startMs)
        assertEquals(0L, sheet.tracks[1].endMs)
    }

    @Test
    fun parsesMultiFileSheet() {
        val cue = """
            TITLE "Live"
            FILE "cd1.flac" WAVE
              TRACK 01 AUDIO
                TITLE "One"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Two"
                INDEX 01 04:00:00
            FILE "cd2.flac" WAVE
              TRACK 03 AUDIO
                TITLE "Three"
                INDEX 01 00:00:00
        """.trimIndent()
        val sheet = CueParser.parse(cue)!!
        assertEquals(3, sheet.tracks.size)
        assertEquals("cd1.flac", sheet.tracks[0].file)
        assertEquals("cd2.flac", sheet.tracks[2].file)
        assertEquals(240_000L, sheet.tracks[0].endMs)
        assertEquals(0L, sheet.tracks[1].endMs)
        assertEquals(0L, sheet.tracks[2].endMs)
    }

    @Test
    fun inheritsPerformerAndDefaultsTitle() {
        val cue = """
            PERFORMER "Global Artist"
            TITLE "Album"
            FILE "a.wav" WAVE
              TRACK 01 AUDIO
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                PERFORMER "Guest"
                INDEX 01 01:00:00
        """.trimIndent()
        val sheet = CueParser.parse(cue)!!
        assertEquals("", sheet.tracks[0].performer)
        assertEquals("Guest", sheet.tracks[1].performer)
        assertEquals("Global Artist", sheet.performer)
        assertEquals("Track 1", sheet.tracks[0].title)
        assertEquals(1, sheet.tracks[0].number)
    }

    @Test
    fun returnsNullWithoutTracks() {
        assertNull(CueParser.parse("TITLE \"nada\"\nREM nada mas"))
        assertNull(CueParser.parse(""))
        assertNull(CueParser.parse("FILE \"x.flac\" WAVE\nTRACK 01 AUDIO\nTITLE sin index"))
    }

    @Test
    fun toleratesGarbageLinesAndWindowsEndings() {
        val cue = "PERFORMER \"A\"\r\nTITLE \"B\"\r\nbasura !!!\r\nFILE \"z.flac\" WAVE\r\nTRACK 99 AUDIO\r\nINDEX 01 00:10:00\r\n"
        val sheet = CueParser.parse(cue)
        assertTrue(sheet != null)
        assertEquals("B", sheet!!.album)
        assertEquals(99, sheet.tracks[0].number)
        assertEquals(10_000L, sheet.tracks[0].startMs)
    }
}
