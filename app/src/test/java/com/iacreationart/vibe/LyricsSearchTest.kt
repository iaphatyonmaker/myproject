package com.iacreationart.vibe

import com.iacreationart.vibe.data.LyricsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsSearchTest {

    @Test
    fun cleansRemasteredSuffix() {
        assertEquals("Bohemian Rhapsody", LyricsRepository.cleanTitle("Bohemian Rhapsody (Remastered 2011)"))
    }

    @Test
    fun cleansFeatSuffix() {
        assertEquals("Yesterday", LyricsRepository.cleanTitle("Yesterday - feat. Some Orchestra"))
    }

    @Test
    fun cleansLiveBracket() {
        assertEquals("Yesterday", LyricsRepository.cleanTitle("Yesterday [Live - feat. Orchestra]"))
    }

    @Test
    fun keepsCleanTitles() {
        assertNull(LyricsRepository.cleanTitle("Yesterday"))
        assertNull(LyricsRepository.cleanTitle("Bohemian Rhapsody"))
    }

    @Test
    fun returnsNullWhenCleaningLeavesNothing() {
        assertNull(LyricsRepository.cleanTitle("(Remastered 2011)"))
    }
}
