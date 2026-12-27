package com.music.bitchord.data.assistant

import com.music.bitchord.data.settings.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantActionTest {

    @Test
    fun `answers feature questions without a network service`() {
        val response = AuvaAssistantClient.answer("Bagaimana cara kerja karaoke?", 0)

        assertTrue(response.reply.contains("lokal"))
        assertNull(response.action)
    }

    @Test
    fun `proposes a bounded relative lyric timing adjustment`() {
        assertEquals(
            AssistantAction.LyricsOffset(750),
            AuvaAssistantClient.answer("lirik lebih cepat", 1_000).action,
        )
        assertEquals(
            AssistantAction.LyricsOffset(-9_750),
            AuvaAssistantClient.answer("lirik lebih cepat", -10_000).action,
        )
    }

    @Test
    fun `proposes explicit wifi quality only when requested`() {
        assertEquals(
            AssistantAction.WifiQuality(AudioQuality.HIGH),
            AuvaAssistantClient.answer("ubah kualitas wifi ke high", 0).action,
        )
    }

    @Test
    fun `rejects unsupported crossfade values`() {
        val response = AuvaAssistantClient.answer("atur crossfade 30 detik", 0)

        assertNull(response.action)
        assertTrue(response.reply.contains("0 sampai 12"))
    }
}
