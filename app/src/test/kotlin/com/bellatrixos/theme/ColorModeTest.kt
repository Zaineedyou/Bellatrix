package com.bellatrixos.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorModeTest {
    @Test
    fun textModeFollowsThePickedColor() {
        assertTrue(ColorMode.isDarkColor(0xFF000000.toInt()))
        assertTrue(ColorMode.isDarkColor(0xFF34235B.toInt()))
        assertFalse(ColorMode.isDarkColor(0xFFFFFFFF.toInt()))
        assertFalse(ColorMode.isDarkColor(0xFF9AD2B6.toInt()))
    }
}
