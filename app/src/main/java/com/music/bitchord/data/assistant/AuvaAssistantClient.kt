package com.music.bitchord.data.assistant

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.EqualizerMode
import com.music.bitchord.data.settings.ThemeMode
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
    data class Shuffle(val enabled: Boolean) : AssistantAction
    data class Repeat(val mode: Int) : AssistantAction
    data class Autoplay(val enabled: Boolean) : AssistantAction
    data class PlaybackSpeed(val speed: Float) : AssistantAction
    data class Equalizer(val enabled: Boolean? = null, val mode: EqualizerMode? = null) : AssistantAction
    data class CrossfadeSmart(val enabled: Boolean) : AssistantAction
    data class SkipSilence(val enabled: Boolean) : AssistantAction
    data class SpatialAudio(val enabled: Boolean) : AssistantAction
    data class Theme(val mode: ThemeMode) : AssistantAction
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

        // 0. Conversational intent first: a plain greeting or thanks must not
        //    trip a playback keyword ("hi", "terima kasih" ...).
        conversationalRequest(text)?.let { return it }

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
            containsAny(text, "antrian", "queue", "daftar putar") ->
                queueSummary(queue, previousSong, currentSong, nextSong)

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

        // Explicit pause/resume words first (avoid matching "putar" inside inquiries).
        if (containsAny(text, "jeda", "pause", "berhenti", "stop musik", "stop lagu")) {
            return AssistantAnswer(
                reply = if (isPlaying) "Saya bisa menjeda musik sekarang. Terapkan?" else "Musik sedang dijeda. Mau saya putar lagi?",
                action = if (isPlaying) AssistantAction.TogglePlayPause else null,
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "lanjutkan musik", "putar lagi", "resume musik", "play lagi")) {
            return AssistantAnswer(
                reply = if (isPlaying) "Musik sedang berputar." else "Saya bisa melanjutkan musik. Terapkan?",
                action = if (isPlaying) null else AssistantAction.TogglePlayPause,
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
            containsAny(lower, "siapa kamu", "kamu siapa", "who are you") ->
                "Saya Auva Assistant, bagian dari aplikasi Auva. Saya bisa mengontrol pemutaran, membaca antrean, mengubah pengaturan audio dan tema, dan menjawab pertanyaan umum$nowPlayingText."

            containsAny(lower, "apa kabar", "how are you") ->
                "Baik, terima kasih! Mau saya putarkan sesuatu, atau ubah pengaturan? Coba: 'putar lagu selanjutnya', 'acak ulang', atau 'jelaskan crossfade'$nowPlayingText."

            containsAny(lower, "jam berapa", "what time", "tanggal berapa", "hari apa") ->
                "Saya tidak membaca jam perangkat secara langsung, tetapi saya bisa mengatur timer tidur atau memutar radio kapan saja — tinggal bilang, misalnya 'timer tidur 30 menit'$nowPlayingText."

            containsAny(lower, "cuaca", "weather", "hujan", "panas") ->
                "Saya tidak punya akses data cuaca langsung. Yang bisa saya bantu: putar playlist santai, atur pemutaran, atau jawab pertanyaan soal musik dan Auva$nowPlayingText."

            containsAny(lower, "jelaskan tentang", "apa itu", "jelaskan") -> {
                val topic = query.substringAfterLast("tentang").trim().trimEnd('?', '.', '!')
                val subject = topic.ifBlank { query.trim().trimEnd('?', '.', '!') }
                "Secara singkat soal \"$subject\": dalam musik/audio, gelombang bunyi menentukan nada (frekuensi) dan volume (amplitudo), sedangkan format seperti Opus/MP3 memampatkannya agar hemat ruang tanpa banyak kehilangan kualitas$nowPlayingText. Sebutkan topik spesifiknya dan saya jawab lebih rinci."
            }

            containsAny(lower, "berapa hasil", "kalkulator") -> {
                val expr = Regex("""-?\d+(?:[+\-*/x×]\s*-?\d+)+""").find(query)?.value
                val result = expr?.let { runCatching { evalSimple(it) }.getOrNull() }
                if (result != null) "Hasil $expr = $result$nowPlayingText."
                else "Sebutkan hitungan sederhana, misalnya '12 * 8' atau '100 + 25'$nowPlayingText."
            }

            containsAny(lower, "berita", "news") ->
                "Saya tidak mengambil berita langsung dari internet. Saya bisa membantu soal musik dan kontrol Auva$nowPlayingText."

            else -> {
                val trimmed = query.trim().trimEnd('?', '.', '!')
                "Saya belum punya jawaban pasti untuk \"$trimmed\", tetapi saya tetap bisa membantu$nowPlayingText. Coba tanyakan: putar lagu selanjutnya, antrean, karaoke, kualitas audio, crossfade, tema gelap/terang, atau jelaskan sebuah topik musik/audio."
            }
        }
    }

    private fun evalSimple(expr: String): Double? {
        // Hanya ekspresi empat-operasi tanpa kurung; * dan / didahulukan.
        val compact = expr.replace(" ", "")
        val tokens = Regex("""-?\d+(?:\.\d+)?|[+\-*/x×]""").findAll(compact).map { it.value }.toList()
        if (tokens.isEmpty() || tokens.size % 2 == 0) return null
        if (tokens.joinToString("") != compact) return null
        val nums = tokens.filterIndexed { i, _ -> i % 2 == 0 }.map { it.toDoubleOrNull() ?: return null }.toMutableList()
        val ops = tokens.filterIndexed { i, _ -> i % 2 == 1 }.toMutableList()
        var guard = 0
        while (ops.any { it == "*" || it == "x" || it == "×" || it == "/" } && guard++ < 50) {
            val i = ops.indexOfFirst { it == "*" || it == "x" || it == "×" || it == "/" }
            val a = nums[i]; val b = nums[i + 1]
            val r = when (ops[i]) { "/" -> if (b == 0.0) return null else a / b; else -> a * b }
            nums[i] = r; nums.removeAt(i + 1); ops.removeAt(i)
        }
        var acc = nums[0]
        for ((idx, op) in ops.withIndex()) {
            acc = when (op) { "+" -> acc + nums[idx + 1]; "-" -> acc - nums[idx + 1]; else -> return null }
        }
        return if (acc == kotlin.math.floor(acc)) acc else Math.round(acc * 100.0) / 100.0
    }

    private fun conversationalRequest(text: String): AssistantAnswer? {
        val t = text.trim()
        return when {
            t in setOf("halo", "hai", "hello", "hi", "hei", "pagi", "siang", "malam", "selamat pagi", "selamat siang", "selamat malam", "halo ai", "halo assistant") ->
                AssistantAnswer(reply = "Halo! Ada yang bisa saya bantu? Saya bisa memutar lagu, mengubah pengaturan, atau menjawab pertanyaan.")
            containsAny(t, "terima kasih", "makasih", "thanks") ->
                AssistantAnswer(reply = "Sama-sama! Ada yang lain?")
            containsAny(t, "apa kabar") ->
                AssistantAnswer(reply = "Kabar baik! Mau saya putarkan sesuatu atau ubah pengaturan?")
            else -> null
        }
    }

    private fun queueSummary(queue: List<Song>, previousSong: Song?, currentSong: Song?, nextSong: Song?): String {
        if (queue.isEmpty()) return "Antrean kosong saat ini."
        val cur = currentSong?.let { "${it.title} - ${it.artist}" } ?: "tidak ada"
        val prev = previousSong?.let { "${it.title} - ${it.artist}" } ?: "tidak ada"
        val next = nextSong?.let { "${it.title} - ${it.artist}" } ?: "tidak ada"
        return "Antrean berisi ${queue.size} lagu. Sedang diputar: $cur. Sebelumnya: $prev. Berikutnya: $next."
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

        // --- Mode toggles & values (semua memakai setter AppSettings yang ada) ---
        if (containsAny(text, "acak", "shuffle")) {
            val on = !containsAny(text, "mati", "nonaktif", "off", "hilangkan")
            return AssistantAnswer(
                reply = "Saya bisa ${if (on) "mengaktifkan" else "mematikan"} mode acak. Terapkan?",
                action = AssistantAction.Shuffle(on),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "ulang lagu", "repeat")) {
            val mode = when {
                containsAny(text, "satu lagu", "lagu ini saja", "single") -> 2
                containsAny(text, "semua", "antrian", "playlist") -> 1
                else -> 0
            }
            val label = when (mode) { 2 -> "satu lagu ini"; 1 -> "seluruh antrean"; else -> "mati" }
            return AssistantAnswer(
                reply = "Saya bisa mengatur ulang ke $label. Terapkan?",
                action = AssistantAction.Repeat(mode),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "autoplay", "putar otomatis")) {
            val on = !containsAny(text, "mati", "nonaktif", "off")
            return AssistantAnswer(
                reply = "Saya bisa ${if (on) "mengaktifkan" else "mematikan"} autoplay setelah antrean habis. Terapkan?",
                action = AssistantAction.Autoplay(on),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "kecepatan putar", "speed", "tempo putar")) {
            val speed = Regex("""(\d+(?:[.,]\d+)?)\s*x""").find(text)?.groupValues?.get(1)
                ?.replace(",", ".")?.toFloatOrNull()
            if (speed == null) {
                return AssistantAnswer(reply = "Sebutkan kecepatannya, misalnya '1.25x' atau '0.8x'.", thinkingSteps = thinking)
            }
            if (speed !in 0.25f..4f) {
                return AssistantAnswer(reply = "Kecepatan harus antara 0.25x dan 4x.", thinkingSteps = thinking)
            }
            return AssistantAnswer(
                reply = "Saya bisa mengatur kecepatan putar ke ${speed}x. Terapkan?",
                action = AssistantAction.PlaybackSpeed(speed),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "equalizer", "ekualiser")) {
            val mode = when {
                containsAny(text, "manual", "slider", "preset") ->
                    com.music.bitchord.data.settings.EqualizerMode.MANUAL
                containsAny(text, "dynamic", "dinamis", "tone pad", "pad") ->
                    com.music.bitchord.data.settings.EqualizerMode.DYNAMIC
                else -> null
            }
            val on = !containsAny(text, "mati", "nonaktif", "off")
            return AssistantAnswer(
                reply = buildString {
                    append("Saya bisa ")
                    if (mode != null) append("mengatur equalizer ke mode ${mode.name.lowercase(Locale.ROOT)}")
                    else append(if (on) "mengaktifkan" else "mematikan") .append(" equalizer")
                    append(". Terapkan?")
                },
                action = AssistantAction.Equalizer(enabled = if (mode == null) on else null, mode = mode),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "smart fade", "fade pintar", "fade cerdas")) {
            val on = !containsAny(text, "mati", "nonaktif", "off")
            return AssistantAnswer(
                reply = "Saya bisa ${if (on) "mengaktifkan" else "mematikan"} smart fade. Terapkan?",
                action = AssistantAction.CrossfadeSmart(on),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "skip silence", "lewati sunyi", "hapus senyap")) {
            val on = !containsAny(text, "mati", "nonaktif", "off")
            return AssistantAnswer(
                reply = "Saya bisa ${if (on) "mengaktifkan" else "mematikan"} skip silence. Terapkan?",
                action = AssistantAction.SkipSilence(on),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "spatial", "spasial", "8d")) {
            val on = !containsAny(text, "mati", "nonaktif", "off")
            return AssistantAnswer(
                reply = "Saya bisa ${if (on) "mengaktifkan" else "mematikan"} audio spasial. Terapkan?",
                action = AssistantAction.SpatialAudio(on),
                thinkingSteps = thinking,
            )
        }
        if (containsAny(text, "tema", "theme", "mode gelap", "mode terang", "dark mode", "light mode")) {
            val mode = when {
                containsAny(text, "terang", "light") -> com.music.bitchord.data.settings.ThemeMode.LIGHT
                containsAny(text, "sistem", "system", "otomatis") -> com.music.bitchord.data.settings.ThemeMode.SYSTEM
                else -> com.music.bitchord.data.settings.ThemeMode.DARK
            }
            return AssistantAnswer(
                reply = "Saya bisa mengganti tema ke ${mode.label}. Terapkan?",
                action = AssistantAction.Theme(mode),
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
