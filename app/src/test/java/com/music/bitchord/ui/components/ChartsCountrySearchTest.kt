package com.music.bitchord.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ChartsCountrySearchTest {
    private val ko = Locale.KOREAN
    private val world = "전 세계"

    private fun finds(code: String, query: String) = KoCharts.matches(code, query, world, ko)

    @Test
    fun findsByShownNameEnglishNameOrCode() {
        assertTrue(finds("KR", "대한"))
        assertTrue(finds("US", "미국"))
        assertTrue(finds("US", "united"))
        assertTrue(finds("KR", "kr"))
        assertTrue(finds(KoCharts.WORLD, "세계"))
        assertTrue(finds("JP", "  "))
    }

    @Test
    fun findsByEverydayNameInitialsAndSpacing() {
        assertTrue(finds("KR", "한국"))
        assertTrue(finds("GB", "uk"))
        assertTrue(finds("US", "ㅁㄱ"))
        assertTrue(finds("KR", "ㄷㅎㅁㄱ"))
        assertTrue(finds("KR", "대한 민국"))
        assertTrue(finds(KoCharts.WORLD, "ㅅㄱ"))
    }

    @Test
    fun leavesOutTheRest() {
        assertFalse(finds("JP", "대한"))
        assertFalse(finds("JP", "kr"))
        assertFalse(finds(KoCharts.WORLD, "zz x"))
        assertFalse(finds("JP", "ㅁㄱ"))
        assertFalse(finds("US", "한국"))
    }
}
