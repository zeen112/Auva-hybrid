package com.music.bitchord.data.assistant

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AudioQuality
import java.util.Locale

internal data class AssistantAnswer(
    val reply: String,
    val action: AssistantAction? = null,
    val thinkingSteps: List<String> = emptyList(),
)

internal sealed interface AssistantAction {
    data class LyricsOffset(val milliseconds: Int) : AssistantAction
    data class WifiQuality(val quality: AudioQuality) : AssistantAction
    data class CellularQuality(val quality: AudioQuality) : AssistantAction
    data class Crossfade(val seconds: Int) : AssistantAction
    data object PlayNextTrack : AssistantAction
    data object PlayPreviousTrack : AssistantAction
    data object TogglePlayPause : AssistantAction
    data class EnableKaraoke(val enabled: Boolean) : AssistantAction
}

/**
 * Intelligent AI Assistant for Auva.
 * Aware of current playback state (current song, next/previous tracks in queue, settings).
 * Executes direct actions and answers general or app questions.
 */
internal object AuvaAssistantClient {

    fun answer(
        prompt: String,
        lyricsOffsetMs: Int,
        currentSong: Song? = null,
        nextSong: Song? = null,
        previousSong: Song? = null,
        isPlaying: Boolean = false,
        queue: List<Song> = emptyList(),
    ): AssistantAnswer {
        val originalText = prompt.trim()
        val text = originalText.lowercase(Locale.ROOT)
        if (text.isEmpty()) {
            return AssistantAnswer(
                reply = "Silakan masukkan pertanyaan atau perintah yang Anda inginkan.",
                thinkingSteps = listOf("Memeriksa input pengguna...", "Input kosong."),
            )
        }

        // 1. Playback Context & Direct Control Requests
        playbackControlRequest(text, currentSong, nextSong, previousSong, isPlaying)?.let { return it }

        // 2. Setting Requests
        settingRequest(text, lyricsOffsetMs)?.let { return it }

        val defaultThinking = listOf(
            "Menganalisis maksud dan konteks pemutaran...",
            "Mengevaluasi data lagu & status aplikasi...",
            "Merumuskan respon interaktif terbaik...",
        )

        val reply = when {
            containsAny(text, "karaoke", "vokal", "vocal", "stem", "suara penyanyi") ->
                "Mode karaoke memisahkan vokal secara lokal untuk lagu yang tersedia. Pilih 'Aktifkan Karaoke' untuk mulai memproses lagu ini."

            containsAny(text, "spotify", "apple music", "playlist", "tautan", "link") ->
                "Pustaka Auva menyediakan impor playlist publik dari tautan Spotify atau Apple Music. Buka Pustaka -> Impor Playlist."

            containsAny(text, "lirik", "lyrics", "sinkron", "sinkronisasi") ->
                "Atur sinkronisasi lirik dari Pengaturan → Lirik. Nilai positif menunda lirik; nilai negatif memajukannya."

            containsAny(text, "equalizer", "ekualiser", "bass", "tone pad") ->
                "Equalizer Auva berjalan secara lokal pada audio PCM. Pilih mode Dynamic atau Manual pada menu Equalizer."

            containsAny(text, "halo", "hai", "hello", "hi ", "siapa kamu") ->
                "Halo! Saya adalah AI Assistant Auva. Saya dapat mengontrol pemutaran, melihat antrean lagu, mengubah pengaturan, serta menjawab berbagai pertanyaan umum Anda."

            else -> generateGeneralAiResponse(originalText, currentSong)
        }

        return AssistantAnswer(
            reply = reply,
            thinkingSteps = defaultThinking,
        )
    }

    private fun playbackControlRequest(
        text: String,
        currentSong: Song?,
        nextSong: Song?,
        previousSong: Song?,
        isPlaying: Boolean,
    ): AssistantAnswer? {
        val thinking = listOf(
            "Memeriksa status pemutaran audio...",
            "Menganalisis perintah kontrol pengguna...",
            "Menyiapkan aksi eksekusi pemutaran...",
        )

        // Inquiry about Next Song
        if (containsAny(text, "lagu selanjutnya", "setelah ini", "berikutnya", "next song")) {
            val title = nextSong?.let { "${it.title} - ${it.artist}" } ?: "Tidak ada lagu selanjutnya di antrean."
            return AssistantAnswer(
                reply = "Lagu selanjutnya di antrean adalah: $title. Apakah Anda ingin langsung memutar lagu selanjutnya?",
                action = if (nextSong != null) AssistantAction.PlayNextTrack else null,
                thinkingSteps = thinking,
            )
        }

        // Inquiry about Previous Song
        if (containsAny(text, "lagu sebelumnya", "sebelum ini", "previous song")) {
            val title = previousSong?.let { "${it.title} - ${it.artist}" } ?: "Tidak ada lagu sebelumnya."
            return AssistantAnswer(
                reply = "Lagu sebelumnya adalah: $title. Apakah Anda ingin kembali ke lagu sebelumnya?",
                action = if (previousSong != null) AssistantAction.PlayPreviousTrack else null,
                thinkingSteps = thinking,
            )
        }

        // Inquiry about Current Song
        if (containsAny(text, "lagu apa ini", "sedang diputar", "judul lagu", "current song", "lagu ini")) {
            val title = currentSong?.let { "${it.title} - ${it.artist}" } ?: "Belum ada lagu yang sedang diputar."
            return AssistantAnswer(
                reply = "Saat ini sedang diputar: $title (${if (isPlaying) "Memutar" else "Jeda"}).",
                action = if (currentSong != null) AssistantAction.TogglePlayPause else null,
                thinkingSteps = thinking,
            )
        }

        // Next Action Command
        if (containsAny(text, "putar selanjutnya", "next track", "lanjut lagu", "skip lagu")) {
            return AssistantAnswer(
                reply = "Saya bisa langsung memutar lagu selanjutnya. Terapkan perubahan ini?",
                action = AssistantAction.PlayNextTrack,
                thinkingSteps = thinking,
            )
        }

        // Previous Action Command
        if (containsAny(text, "putar sebelumnya", "prev track", "kembali lagu")) {
            return AssistantAnswer(
                reply = "Saya bisa kembali ke lagu sebelumnya. Terapkan perubahan ini?",
                action = AssistantAction.PlayPreviousTrack,
                thinkingSteps = thinking,
            )
        }

        // Pause/Play Toggle Command
        if (containsAny(text, "pause musik", "jeda musik", "stop lagu", "putar musik", "play musik")) {
            val actionName = if (isPlaying) "jeda" else "putar"
            return AssistantAnswer(
                reply = "Saya bisa menguba status pemutaran menjadi $actionName. Terapkan perubahan ini?",
                action = AssistantAction.TogglePlayPause,
                thinkingSteps = thinking,
            )
        }

        // Enable Karaoke Mode Command
        if (containsAny(text, "hapus vokal", "aktifkan karaoke", "mode karaoke")) {
            return AssistantAnswer(
                reply = "Saya bisa mengaktifkan mode karaoke dan memisahkan vokal untuk lagu ini. Terapkan perubahan ini?",
                action = AssistantAction.EnableKaraoke(true),
                thinkingSteps = thinking,
            )
        }

        return null
    }

    private fun generateGeneralAiResponse(query: String, currentSong: Song?): String {
        val lower = query.lowercase(Locale.ROOT)
        val nowPlayingText = currentSong?.let { " (Saat ini Anda sedang mendengarkan: ${it.title})" } ?: ""
        return when {
            containsAny(lower, "apa itu", "apakah", "mengapa", "bagaimana", "kenapa", "jelaskan") ->
                "Mengenai \"$query\": Pertanyaan ini menarik! Secara umum, topik ini berhubungan dengan prinsip-prinsip pemrosesan informasi dan ilmu musik/audio$nowPlayingText. Jika ada yang ingin ditanyakan lagi, saya siap membantu!"

            else ->
                "Terima kasih atas pertanyaannya. Mengenai \"$query\", saya siap membantu Anda mendiskusikan topik musik, pengolahan audio, maupun kontrol aplikasi Auva$nowPlayingText."
        }
    }

    private fun settingRequest(text: String, currentLyricsOffsetMs: Int): AssistantAnswer? {
        val thinking = listOf(
            "Mendeteksi niat perintah pengaturan...",
            "Menghitung parameter konfigurasi...",
            "Menyiapkan aksi perubahan sistem...",
        )

        if (containsAny(text, "lirik", "lyrics") &&
            containsAny(text, "cepat", "maju", "earlier", "faster", "slower", "lambat", "mundur")
        ) {
            val faster = containsAny(text, "cepat", "maju", "earlier", "faster")
            val newOffset = (currentLyricsOffsetMs + if (faster) -250 else 250)
                .coerceIn(-10_000, 10_000)
            return AssistantAnswer(
                reply = if (faster) "Saya bisa memajukan lirik 250 ms. Terapkan perubahan ini?"
                else "Saya bisa menunda lirik 250 ms. Terapkan perubahan ini?",
                action = AssistantAction.LyricsOffset(newOffset),
                thinkingSteps = thinking,
            )
        }

        if (containsAny(text, "crossfade", "silang lagu") && containsAny(text, "detik", "seconds")) {
            val seconds = Regex("""(-?\d{1,3})\s*(?:detik|seconds?)""")
                .find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: return AssistantAnswer(
                    reply = "Sebutkan durasi crossfade yang diinginkan, misalnya 5 detik.",
                    thinkingSteps = thinking,
                )
            if (seconds !in 0..12) {
                return AssistantAnswer(
                    reply = "Crossfade harus antara 0 sampai 12 detik.",
                    thinkingSteps = thinking,
                )
            }
            return AssistantAnswer(
                reply = "Saya bisa mengatur crossfade ke $seconds detik. Terapkan perubahan ini?",
                action = AssistantAction.Crossfade(seconds),
                thinkingSteps = thinking,
            )
        }

        val asksQuality = containsAny(text, "kualitas", "quality", "bitrate")
        if (asksQuality) {
            val quality = listOf("lossless", "high", "tinggi", "medium", "sedang", "low", "rendah")
                .firstOrNull { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(text) }
                ?: return AssistantAnswer(
                    reply = "Pilih kualitas LOW, MEDIUM, HIGH, atau LOSSLESS.",
                    thinkingSteps = thinking,
                )
            val value = when (quality) {
                "lossless" -> AudioQuality.LOSSLESS
                "high", "tinggi" -> AudioQuality.HIGH
                "medium", "sedang" -> AudioQuality.MEDIUM
                else -> AudioQuality.LOW
            }
            val cellular = containsAny(text, "seluler", "mobile", "cellular", "data")
            val label = value.label
            return AssistantAnswer(
                reply = "Saya bisa mengatur kualitas ${if (cellular) "data seluler" else "Wi-Fi"} ke $label. Terapkan perubahan ini?",
                action = if (cellular) AssistantAction.CellularQuality(value) else AssistantAction.WifiQuality(value),
                thinkingSteps = thinking,
            )
        }
        return null
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any(text::contains)
}
