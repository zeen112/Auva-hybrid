package com.music.bitchord.playback.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkTransferWindowTest {

    @Test
    fun `idle gaps do not make a fast transfer look slow`() {
        val window = NetworkTransferWindow()
        val chunk = 48 * 1024

        assertNull(window.record(chunk, 1_000L))
        assertNull(window.record(chunk, 1_800L))
        assertNull(window.record(chunk, 8_000L))
        assertNull(window.record(chunk, 9_000L))
        assertNull(window.record(chunk, 10_000L))

        assertEquals((chunk.toLong() * 4L * 8L / 3_000L).toInt(), window.record(chunk, 11_000L))
    }

    @Test
    fun `elapsed clock starting at zero is a valid first sample`() {
        val window = NetworkTransferWindow()
        val chunk = 48 * 1024

        assertNull(window.record(chunk, 0L))
        assertNull(window.record(chunk, 800L))
        assertNull(window.record(chunk, 1_600L))
        assertNull(window.record(chunk, 2_400L))

        assertEquals((chunk.toLong() * 5L * 8L / 3_200L).toInt(), window.record(chunk, 3_200L))
    }
}
