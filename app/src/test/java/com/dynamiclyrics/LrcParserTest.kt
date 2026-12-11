package com.dynamiclyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LrcParserTest {
    private val lrc = """
        [ar:Someone]
        [00:01.50] First
        [00:05.00]Second
        [00:10.250][00:20.5]Chorus
        [00:30.00]
    """.trimIndent()

    @Test
    fun parsesLinesAndMultipleTimestamps() {
        val l = LrcParser.parse(lrc)
        assertEquals(5, l.lines.size)
        assertEquals(1500L, l.lines[0].timeMs)
        assertEquals("First", l.lines[0].text)
        assertEquals(10250L, l.lines[2].timeMs)
        assertEquals(20500L, l.lines[3].timeMs)
        assertEquals("Chorus", l.lines[3].text)
    }

    @Test
    fun findsCurrentLine() {
        val l = LrcParser.parse(lrc)
        assertEquals(-1, l.indexAt(1000))
        assertEquals(0, l.indexAt(1500))
        assertEquals(1, l.indexAt(9999))
        assertEquals(3, l.indexAt(25000))
        assertEquals(4, l.indexAt(99999))
    }
}
