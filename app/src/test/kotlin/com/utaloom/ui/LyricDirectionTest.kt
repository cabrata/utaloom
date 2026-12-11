package com.utaloom.ui

import org.junit.Assert.*
import org.junit.Test

class LyricDirectionTest {
    @Test fun dominantScriptIgnoresDigitsAndPunctuation() {
        assertTrue(isRtlLyric("مرحبا بالعالم 123!"))
        assertTrue(isRtlLyric("שלום עולם"))
        assertFalse(isRtlLyric("Hello world"))
        assertFalse(isRtlLyric("123 !"))
        assertFalse(isRtlLyric(""))
        assertTrue(isRtlLyric("مرحبا x"))
        assertFalse(isRtlLyric("سلام hello world"))
    }
}
